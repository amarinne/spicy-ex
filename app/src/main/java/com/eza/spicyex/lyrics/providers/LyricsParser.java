package com.eza.spicyex.lyrics.providers;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.eza.spicyex.lyrics.catalog.SpicyOrgProtocol;


import com.eza.spicyex.lyrics.SpicyOrgPolicy;

import android.content.Context;
import com.eza.spicyex.lyrics.catalog.ProviderFailure;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.Json;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.language.SpicyJapaneseChineseProcessor;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.SyllableCanonicalizer;

import com.eza.spicyex.lyrics.ProviderTimingPolicy;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.eza.spicyex.xposed.platform.XpLog;
import static com.eza.spicyex.lyrics.LyricUtils.cleanInvisibles;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;
import static com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri;

/** Source adapters for remote (Apple Music, Spicy-shaped JSON) and LRCLIB lyric payloads. */
public final class LyricsParser implements LyricsRepository.Parser {
    private static final String TAG = "[SpotifyPlusSpicyParser]";
    static final Pattern LRC_TIMESTAMP = Pattern.compile("^\\[(\\d{1,3}):(\\d{2})(?:\\.(\\d{1,3}))?\\]\\s*(.*)$");
    private static final String[] SMALL_INTS = new String[64];
    static {
        for (int i = 0; i < SMALL_INTS.length; i++) SMALL_INTS[i] = Integer.toString(i);
    }

    private static String smallIntString(int i) {
        return i >= 0 && i < SMALL_INTS.length ? SMALL_INTS[i] : Integer.toString(i);
    }

    private final Finalizer finalizer;

    public LyricsParser(Finalizer finalizer) {
        this.finalizer = finalizer;
    }

    @Override
    public LyricsDocument parseSpicyLyrics(Context context, SpotifyTrack track, String raw, boolean fromCache) {
        return parseSpicyDocument(context, track, raw, fromCache, false);
    }

    @Override
    public LyricsDocument parseSpicyOrgLyrics(Context context, SpotifyTrack track, String raw) {
        SpicyOrgProtocol.body(raw, trackIdFromUri(track == null ? "" : track.uri));
        return parseSpicyDocument(context, track, raw, false, true);
    }

    private LyricsDocument parseSpicyDocument(Context context, SpotifyTrack track, String raw,
                                               boolean fromCache, boolean org) {
        log(TAG + " parseSpicyLyrics track=" + (track == null ? "null" : safe(track.uri))
                + " fromCache=" + fromCache + " bytes=" + (raw == null ? 0 : raw.length()));
        if (!org && raw != null && !raw.isEmpty()) {
            LyricsDocument streamed = tryParseSpicyStreaming(context, track, raw, fromCache);
            if (streamed != null) return streamed;
        }
        return parseSpicyDocumentDom(context, track, raw, fromCache, org);
    }

    private LyricsDocument parseSpicyDocumentDom(Context context, SpotifyTrack track, String raw,
                                                 boolean fromCache, boolean org) {
        SpicyResponseMetadata metadata = new SpicyResponseMetadata();
        JsonElement envelope = JsonParser.parseString(raw);
        boolean noticePresent = SpicyQueryEnvelope.noticePresent(envelope);
        JsonElement selected = envelope;
        if (envelope.isJsonObject() && envelope.getAsJsonObject().has("queries")) {
            selected = SpicyQueryEnvelope.result(envelope);
            if (selected == null) throw new IllegalStateException("Apple Music operation 0 missing");
        }
        JsonElement root = unpackSpicyPayloads(selected, metadata, false);
        JsonObject data = findLyricsData(root);
        if (data == null) throw new IllegalStateException("lyrics data not found");

        String type = Json.optString(data, "Type", "type");
        String language = Json.optString(data, "Language", "language");
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.startTimeMs = secondsToMs(Json.optDouble(data, 0d, "StartTime", "startTime"));
        doc.type = type == null ? "Unknown" : type;
        doc.language = language == null ? "" : language;
        doc.fetchSource = fromCache ? "apple_music_cache" : "apple_music";
        doc.spicyPackedPayload = metadata.packedPayload;
        doc.spicyEnvelopeNoticePresent = noticePresent;
        doc.spicyQueryStatus = metadata.queryStatus != null ? metadata.queryStatus : 200;
        doc.spicyFormat = metadata.format == null ? "" : metadata.format;
        doc.spicyPoisoned = false;
        doc.spicyQualityReason = null;
        doc.provider = providerLabelFromSource(firstNonBlank(
                Json.optString(data, "source", "Source", "Provider", "provider"),
                Json.findFirstString(root, "source", "Source", "Provider", "provider")
        ), type);
        doc.songWriters = joinSongWriters(Json.optArray(data, "SongWriters", "songWriters", "Writers"));
        if (org) {
            doc.fetchSource = "spicy_org";
            doc.spicyOrgFetchedAtMs = System.currentTimeMillis();
            doc.spicyOrgRawPayload = raw;
            doc.spicyOrgSource = safe(Json.optString(data, "source"));
            switch (doc.spicyOrgSource) {
                case "spicy_lyrics": doc.provider = "Spicy Lyrics"; break;
                case "apple_music": doc.provider = "Apple Music"; break;
                case "spotify": doc.provider = "Spotify (Musixmatch)"; break;
                default: doc.provider = "Unknown";
            }
            JsonObject credit = Json.optObject(data, "UploadAttribution");
            JsonObject uploader = Json.optObject(credit, "Uploader");
            JsonObject maker = Json.optObject(credit, "Maker");
            doc.spicyOrgUploader = safe(Json.optString(uploader, "username"));
            doc.spicyOrgUploaderUrl = safe(Json.optString(uploader, "url"));
            doc.spicyOrgMaker = safe(Json.optString(maker, "username"));
            doc.spicyOrgMakerUrl = safe(Json.optString(maker, "url"));
            if ("spicy_lyrics".equals(doc.spicyOrgSource)
                    && (isBlank(doc.spicyOrgUploader) || !validCreditUrl(doc.spicyOrgUploaderUrl)
                    || (!isBlank(doc.spicyOrgMaker) && !validCreditUrl(doc.spicyOrgMakerUrl)))) {
                throw new IllegalArgumentException("Missing Spicy Lyrics contributor credit");
            }
        }
        JsonArray selectedLines = Json.optArray(data, "Lines", "lines", "Content", "content");
        log(TAG + " spicy parse selected type=" + type + " candidateLines=" + (selectedLines == null ? 0 : selectedLines.size()));

        if ("Static".equalsIgnoreCase(type)) {
            parseStatic(data, doc);
        } else if ("Line".equalsIgnoreCase(type)) {
            parseLine(data, doc);
        } else if ("Syllable".equalsIgnoreCase(type)) {
            parseSyllable(data, doc);
        } else {
            throw new IllegalStateException("unsupported lyrics type " + type);
        }

        finalizeParsedDocument(context, doc);
        return doc;
    }

    @Override
    public LyricsDocument parseLrclibLyrics(Context context, SpotifyTrack track, String body) {
        JsonElement root = JsonParser.parseString(body);
        List<JsonObject> candidates = new ArrayList<>();
        if (root.isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray()) {
                if (element.isJsonObject()) candidates.add(element.getAsJsonObject());
            }
        } else if (root.isJsonObject()) {
            candidates.add(root.getAsJsonObject());
        }
        return parseLrclibCandidates(context, track, candidates);
    }

    /**
     * Builds a document from merged LRCLIB candidates gathered across query variants
     * (raw title, normalized title, free-text fallback). Raw-variant results must come first;
     * residual ties keep their order so exact remaster records win.
     */
    LyricsDocument parseLrclibCandidates(Context context, SpotifyTrack track, List<JsonObject> candidates) {
        double trackDurationSec = track == null || track.duration <= 0 ? -1d : track.duration / 1000d;
        int best = LrclibQueryPlanner.pickBest(candidates, trackDurationSec);
        if (best < 0) throw ProviderFailure.notFound("no LRCLIB result");
        JsonObject chosen = candidates.get(best);

        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.fetchSource = "lrclib";
        doc.provider = "LRCLIB";
        doc.language = "";

        String synced = Json.optString(chosen, "syncedLyrics");
        if (!isBlank(synced)) {
            doc.type = "Line";
            parseLrcLines(synced, doc);
        } else {
            doc.type = "Static";
            parsePlainLines(Json.optString(chosen, "plainLyrics"), doc);
        }
        finalizeParsedDocument(context, doc);
        return doc;
    }

    /**
     * AMLL TTML DB adapter: word-timed community TTML becomes a {@code Word} document through
     * the same finalizer as every other source, so downstream lanes see identical shape.
     */
    public LyricsDocument parseAmllTtml(Context context, SpotifyTrack track, String ttml) {
        try {
            LyricsDocument doc = AmllTtmlParser.parse(ttml,
                    trackIdFromUri(track == null ? "" : track.uri),
                    track == null ? 0 : Math.max(0, track.duration));
            finalizeParsedDocument(context, doc);
            return doc;
        } catch (RuntimeException rethrown) {
            throw rethrown;
        } catch (Exception malformed) {
            throw new IllegalStateException("AMLL TTML parse failed: " + malformed.getMessage(),
                    malformed);
        }
    }

    void parseLrcLines(String synced, LyricsDocument doc) {
        String[] rawLines = synced.split("\\r?\\n");
        for (String rawLine : rawLines) {
            Matcher matcher = LRC_TIMESTAMP.matcher(cleanInvisibles(rawLine));
            if (!matcher.matches()) continue;
            long minutes = parseLongSafe(matcher.group(1));
            long seconds = parseLongSafe(matcher.group(2));
            String fraction = matcher.group(3);
            long millis = 0;
            if (fraction != null && !fraction.isEmpty()) {
                String ms = (fraction + "000").substring(0, 3);
                millis = parseLongSafe(ms);
            }
            String text = cleanInvisibles(matcher.group(4));
            LyricsLine line = new LyricsLine();
            line.startMs = minutes * 60000 + seconds * 1000 + millis;
            if (doc.startTimeMs <= 0 && line.startMs > 0) doc.startTimeMs = line.startMs;
            line.text = isBlank(text) ? "♪" : text;
            line.interlude = isBlank(text);
            applySecondaryText(line, new JsonObject());
            doc.lines.add(line);
        }
        collapseShortLrcGaps(doc);
    }

    /**
     * LRC files mark the end of a sung line with an empty timestamp ("[00:20.779]"). Every one of
     * those became an interlude row, so a 1.5s breath between two lines showed the interlude dots.
     * An empty line now ends the line before it, and stays an interlude only when the silence up
     * to the next line is long enough to be one ({@link LyricTimeline#INTERLUDE_SHOW_THRESHOLD_MS}).
     */
    static void collapseShortLrcGaps(LyricsDocument doc) {
        java.util.List<LyricsLine> lines = doc.lines;
        LyricsLine previousVocal = null;
        for (int i = 0; i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            if (!line.interlude) {
                previousVocal = line;
                continue;
            }
            if (previousVocal != null && previousVocal.endMs <= previousVocal.startMs
                    && line.startMs > previousVocal.startMs) {
                previousVocal.endMs = line.startMs;
            }
            long nextStart = -1;
            for (int j = i + 1; j < lines.size(); j++) {
                if (!lines.get(j).interlude) {
                    nextStart = lines.get(j).startMs;
                    break;
                }
            }
            // No vocal after it: the song's tail, handled by the end-of-song interlude rule.
            boolean tooShort = nextStart < 0
                    || nextStart - line.startMs < ProviderTimingPolicy.INTERLUDE_SHOW_THRESHOLD_MS;
            if (tooShort && previousVocal != null) {
                lines.remove(i);
                i--;
            }
        }
    }

    private void parsePlainLines(String plain, LyricsDocument doc) {
        if (isBlank(plain)) return;
        long cursor = 0;
        for (String rawLine : plain.split("\\r?\\n")) {
            String text = cleanInvisibles(rawLine);
            if (isBlank(text)) continue;
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = cursor;
            line.endMs = cursor + 3500;
            cursor += 3500;
            applySecondaryText(line, new JsonObject());
            doc.lines.add(line);
        }
    }

    private void parseStatic(JsonObject data, LyricsDocument doc) {
        JsonArray lines = Json.optArray(data, "Lines", "lines");
        if (lines == null) return;
        long cursor = 0;
        for (JsonElement lineElement : lines) {
            if (!lineElement.isJsonObject()) continue;
            JsonObject object = lineElement.getAsJsonObject();
            String text = SpicyOrgPolicy.isRestricted(doc)
                    ? safe(Json.optString(object, "Text", "text"))
                    : cleanInvisibles(Json.optString(object, "Text", "text"));
            if (isBlank(text)) continue;
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = cursor;
            line.endMs = cursor + 3500;
            cursor += 3500;
            applySecondaryText(line, object);
            doc.lines.add(line);
        }
    }

    private void parseLine(JsonObject data, LyricsDocument doc) {
        JsonArray content = Json.optArray(data, "Content", "content");
        if (content == null) return;
        for (JsonElement item : content) {
            if (!item.isJsonObject()) continue;
            JsonObject object = item.getAsJsonObject();
            String type = Json.optString(object, "Type", "type");
            if (type == null || "Vocal".equalsIgnoreCase(type)) {
                String text = SpicyOrgPolicy.isRestricted(doc)
                    ? safe(Json.optString(object, "Text", "text"))
                    : cleanInvisibles(Json.optString(object, "Text", "text"));
                if (isBlank(text)) continue;
                LyricsLine line = new LyricsLine();
                line.text = text;
                line.startMs = secondsToMs(Json.optDouble(object, 0d, "StartTime", "startTime"));
                line.endMs = secondsToMs(Json.optDouble(object, 0d, "EndTime", "endTime"));
                line.oppositeAligned = Json.optBoolean(object, false, "OppositeAligned", "oppositeAligned");
                applySecondaryText(line, object);
                doc.lines.add(line);
            } else if ("Interlude".equalsIgnoreCase(type)) {
                LyricsLine line = new LyricsLine();
                line.text = "♪";
                line.interlude = true;
                line.startMs = secondsToMs(Json.optDouble(object, 0d, "StartTime", "startTime"));
                line.endMs = secondsToMs(Json.optDouble(object, 0d, "EndTime", "endTime"));
                doc.lines.add(line);
            }
        }
    }

    private void parseSyllable(JsonObject data, LyricsDocument doc) {
        JsonArray content = Json.optArray(data, "Content", "content");
        if (content == null) return;
        for (JsonElement item : content) {
            if (!item.isJsonObject()) continue;
            JsonObject object = item.getAsJsonObject();
            String type = Json.optString(object, "Type", "type");
            if (type != null && !"Vocal".equalsIgnoreCase(type)) continue;
            JsonObject lead = Json.optObject(object, "Lead", "lead");
            if (lead == null) continue;
            JsonArray syllables = Json.optArray(lead, "Syllables", "syllables");
            String providerLineText = firstNonBlank(
                    Json.optString(lead, "Text", "text"),
                    Json.optString(object, "Text", "text"));
            if (!SpicyOrgPolicy.isRestricted(doc)) providerLineText = cleanInvisibles(providerLineText);
            long lineStartMs = secondsToMs(Json.optDouble(lead,
                    Json.optDouble(object, 0d, "StartTime", "startTime"), "StartTime", "startTime"));
            long lineEndMs = secondsToMs(Json.optDouble(lead,
                    Json.optDouble(object, 0d, "EndTime", "endTime"), "EndTime", "endTime"));
            ParsedSyllableLine parsed = parseSyllableLine(syllables, providerLineText,
                    lineStartMs, lineEndMs, "line-" + lineStartMs + "-" + lineEndMs,
                    SpicyOrgPolicy.isRestricted(doc));
            if (parsed == null || isBlank(parsed.text)) continue;

            LyricsLine line = new LyricsLine();
            line.text = parsed.text;
            line.startMs = lineStartMs;
            line.endMs = lineEndMs;
            line.oppositeAligned = Json.optBoolean(object, false, "OppositeAligned", "oppositeAligned");
            line.syllables = parsed.segments;

            String transliterated = joinSecondarySyllables(syllables, line.syllables,
                    "TransliteratedText", "transliteratedText", "RomanizedText", "romanizedText");
            if (SpicyTextDetection.allowsProviderTransliteration(line.text, transliterated)) {
                line.romanizedText = transliterated;
            }
            String translated = joinSecondarySyllables(syllables, line.syllables,
                    "ProviderTranslatedText", "providerTranslatedText",
                    "TranslatedText", "translatedText", "Translation", "translation");
            captureProviderTranslation(line, translated, providerTranslationLanguage(lead));
            line.backgroundLines = parseBackgroundLines(object, SpicyOrgPolicy.isRestricted(doc));
            applySecondaryText(line, lead);
            applySecondaryText(line, object);
            doc.lines.add(line);
        }
    }

    void applySecondaryText(LyricsLine line, JsonObject object) {
        String providerRomanized = cleanInvisibles(firstNonBlank(
                Json.optString(object, "TransliteratedText", "transliteratedText"),
                Json.optString(object, "RomanizedText", "romanizedText", "RomanisedText", "romanisedText")
        ));
        if (SpicyTextDetection.allowsProviderTransliteration(line.text, providerRomanized)) {
            line.romanizedText = providerRomanized;
        }

        String translated = cleanInvisibles(Json.optString(object,
                "ProviderTranslatedText", "providerTranslatedText",
                "TranslatedText", "translatedText", "Translation", "translation"));
        captureProviderTranslation(line, translated, providerTranslationLanguage(object));

        line.japaneseReading = SpicyJapaneseChineseProcessor.finalizeParsedJapaneseReading(
                com.eza.spicyex.lyrics.language.JapaneseReadingJson.fromJson(object, line.text),
                line.text);
        if (line.japaneseReading != null && !line.japaneseReading.groups.isEmpty()
                && !isBlank(line.japaneseReading.romaji)) {
            line.romanizedText = line.japaneseReading.romaji;
        }
    }

    public static JapaneseReading parseJapaneseReading(JsonObject object) {
        return com.eza.spicyex.lyrics.language.JapaneseReadingJson.fromJson(object);
    }

    private static List<BackgroundLine> parseBackgroundLines(JsonObject object, boolean preserveMarks) {
        ArrayList<BackgroundLine> out = new ArrayList<>();
        JsonArray backgrounds = Json.optArray(object, "Background", "background");
        if (backgrounds == null || backgrounds.isEmpty()) return out;
        for (JsonElement element : backgrounds) {
            if (!element.isJsonObject()) continue;
            JsonObject bg = element.getAsJsonObject();
            JsonArray syllables = Json.optArray(bg, "Syllables", "syllables");
            if (syllables == null || syllables.isEmpty()) continue;
            BackgroundLine line = new BackgroundLine();
            line.startMs = secondsToMs(Json.optDouble(bg, 0d, "StartTime", "startTime"));
            line.endMs = secondsToMs(Json.optDouble(bg, line.startMs / 1000d, "EndTime", "endTime"));
            ParsedSyllableLine parsed = parseSyllableLine(syllables,
                    Json.optString(bg, "Text", "text"), line.startMs, line.endMs,
                    "background-" + line.startMs + "-" + line.endMs, preserveMarks);
            if (parsed == null) continue;
            line.syllables = parsed.segments;
            line.text = parsed.text;
            String bgRomanized = cleanInvisibles(firstNonBlank(
                    Json.optString(bg, "TransliteratedText", "transliteratedText",
                            "RomanizedText", "romanizedText", "RomanisedText", "romanisedText"),
                    joinSecondarySyllables(syllables, line.syllables, "TransliteratedText", "transliteratedText"),
                    joinSecondarySyllables(syllables, line.syllables, "RomanizedText", "romanizedText")
            ));
            if (SpicyTextDetection.allowsProviderTransliteration(line.text, bgRomanized)) {
                line.romanizedText = bgRomanized;
            }
            line.providerTranslatedText = firstNonBlank(
                    cleanInvisibles(Json.optString(bg,
                            "ProviderTranslatedText", "providerTranslatedText",
                            "TranslatedText", "translatedText", "Translation", "translation")),
                    joinSecondarySyllables(syllables, line.syllables,
                            "ProviderTranslatedText", "providerTranslatedText",
                            "TranslatedText", "translatedText", "Translation", "translation")
            );
            line.providerTranslationLanguage = providerTranslationLanguage(bg);
            out.add(line);
        }
        return out;
    }

    private static void captureProviderTranslation(LyricsLine line, String translated, String language) {
        if (line == null) return;
        String value = cleanInvisibles(translated);
        if (isBlank(line.providerTranslatedText) && !isBlank(value) && !value.equals(line.text)) {
            line.providerTranslatedText = value;
        }
        if (isBlank(line.providerTranslationLanguage) && !isBlank(language)) {
            line.providerTranslationLanguage = language;
        }
    }

    private static String providerTranslationLanguage(JsonObject object) {
        if (object == null) return "";
        return cleanInvisibles(Json.optString(object,
                "ProviderTranslationLanguage", "providerTranslationLanguage",
                "TranslatedTextLanguage", "translatedTextLanguage",
                "TranslationLanguage", "translationLanguage"));
    }

    static ParsedSyllableLine parseSyllableLine(JsonArray syllables, String providerLine,
                                                        long lineStartMs, long lineEndMs, String lineId) {
        return parseSyllableLine(syllables, providerLine, lineStartMs, lineEndMs, lineId, false);
    }

    private static ParsedSyllableLine parseSyllableLine(JsonArray syllables, String providerLine,
                                                        long lineStartMs, long lineEndMs, String lineId,
                                                        boolean preserveMarks) {
        if (syllables == null || syllables.isEmpty()) return null;
        ArrayList<SyllableSegment> segments = new ArrayList<>();
        long fallbackDuration = Math.max(1, lineEndMs - lineStartMs);
        long fallbackStep = Math.max(1, fallbackDuration / Math.max(1, syllables.size()));
        for (int i = 0; i < syllables.size(); i++) {
            JsonElement element = syllables.get(i);
            if (!element.isJsonObject()) continue;
            JsonObject syllable = element.getAsJsonObject();
            String rawText = preserveMarks ? safe(Json.optString(syllable, "Text", "text"))
                    : cleanSyllableTextPreserveEdges(Json.optString(syllable, "Text", "text"));
            if (isBlank(rawText)) continue;
            String text = rawText.trim();
            if (text.isEmpty()) continue;
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = smallIntString(i);
            seg.text = text;
            seg.sourceText = rawText;
            seg.providerPartOfWord = providerPartOfWord(syllable);
            long fallbackStart = lineStartMs + fallbackStep * i;
            long fallbackEnd = i == syllables.size() - 1 ? lineEndMs : fallbackStart + fallbackStep;
            seg.startMs = secondsToMs(Json.optDouble(syllable, fallbackStart / 1000d, "StartTime", "startTime"));
            seg.endMs = secondsToMs(Json.optDouble(syllable, fallbackEnd / 1000d, "EndTime", "endTime"));
            if (seg.endMs <= seg.startMs) seg.endMs = Math.min(lineEndMs, seg.startMs + fallbackStep);
            if (seg.endMs <= seg.startMs) seg.endMs = seg.startMs + 1;
            seg.totalMs = Math.max(0, seg.endMs - seg.startMs);
            segments.add(seg);
        }
        if (segments.isEmpty()) return null;
        CanonicalLine canonical = SyllableCanonicalizer.canonicalize(lineId, providerLine, segments);
        return new ParsedSyllableLine(SyllableCanonicalizer.displayText(canonical, segments), segments);
    }

    private static String cleanSyllableTextPreserveEdges(String value) {
        return com.eza.spicyex.lyrics.reading.CodePointRanges.cleanInvisiblesPreserveEdges(value);
    }

    private static Boolean providerPartOfWord(JsonObject syllable) {
        if (syllable == null) return null;
        JsonElement el = syllable.get("IsPartOfWord");
        if (el == null || el.isJsonNull()) el = syllable.get("isPartOfWord");
        if (el == null || !el.isJsonPrimitive()) return null;
        com.google.gson.JsonPrimitive primitive = el.getAsJsonPrimitive();
        if (!primitive.isBoolean() && !primitive.isString()) return null;
        return primitive.getAsBoolean();
    }

    private static String joinSecondarySyllables(JsonArray syllables, List<SyllableSegment> segments,
                                                  String... textKeys) {
        if (syllables == null || segments == null) return "";
        StringBuilder out = null;
        SyllableSegment previousNonBlank = null;
        for (int i = 0, n = segments.size(); i < n; i++) {
            SyllableSegment segment = segments.get(i);
            int sourceIndex;
            try {
                sourceIndex = Integer.parseInt(segment.spanId);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (sourceIndex < 0 || sourceIndex >= syllables.size()) continue;
            JsonElement element = syllables.get(sourceIndex);
            if (!element.isJsonObject()) continue;
            JsonObject syllable = element.getAsJsonObject();
            String raw = Json.optString(syllable, textKeys);
            if (raw == null || raw.isEmpty()) continue;
            String text = cleanInvisibles(raw);
            if (isBlank(text)) continue;
            if (out == null) out = new StringBuilder();
            if (out.length() > 0 && !Character.isWhitespace(out.codePointBefore(out.length()))) {
                if (previousNonBlank != null && previousNonBlank.boundaryAfter) out.append(' ');
            }
            out.append(text);
            previousNonBlank = segment;
        }
        return out == null ? "" : out.toString().trim();
    }

    static final class ParsedSyllableLine {
        final String text;
        final List<SyllableSegment> segments;
        ParsedSyllableLine(String text, List<SyllableSegment> segments) {
            this.text = text;
            this.segments = segments;
        }
    }

    private static JsonElement unpackSpicyPayloads(JsonElement element, SpicyResponseMetadata metadata, boolean queryResultData) {
        if (element == null || element.isJsonNull()) return element;
        if (SpicyObjPack.isPackedPayload(element)) {
            if (queryResultData) metadata.packedPayload = true;
            JsonElement unpacked = SpicyObjPack.unpack(element);
            log(TAG + " unpacked SLObjPack Spicy payload");
            return unpacked;
        }
        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            JsonArray out = null;
            int size = arr.size();
            for (int i = 0; i < size; i++) {
                JsonElement child = arr.get(i);
                JsonElement unpacked = unpackSpicyPayloads(child, metadata, false);
                if (out == null && unpacked != child) {
                    out = new JsonArray(size);
                    for (int j = 0; j < i; j++) out.add(arr.get(j));
                }
                if (out != null) out.add(unpacked);
            }
            return out != null ? out : arr;
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            boolean resultObject = isSpicyQueryResultObject(object);
            if (resultObject) captureSpicyQueryMetadata(object, metadata);
            JsonObject out = null;
            int seen = 0;
            for (java.util.Map.Entry<String, JsonElement> entry : object.entrySet()) {
                String key = entry.getKey();
                JsonElement val = entry.getValue();
                boolean resultData = resultObject && ("data".equals(key) || "Data".equals(key));
                JsonElement unpacked = unpackSpicyPayloads(val, metadata, resultData);
                if (out == null && unpacked != val) {
                    out = new JsonObject();
                    int copied = 0;
                    for (java.util.Map.Entry<String, JsonElement> prev : object.entrySet()) {
                        if (copied++ == seen) break;
                        out.add(prev.getKey(), prev.getValue());
                    }
                }
                if (out != null) out.add(key, unpacked);
                seen++;
            }
            return out != null ? out : object;
        }
        return element;
    }

    private static boolean isSpicyQueryResultObject(JsonObject object) {
        return Json.optElement(object, "data", "Data") != null
                && (Json.optElement(object, "httpStatus", "HttpStatus", "status", "Status") != null
                || Json.optElement(object, "format", "Format") != null);
    }

    private static void captureSpicyQueryMetadata(JsonObject result, SpicyResponseMetadata metadata) {
        if (metadata.queryStatus == null) metadata.queryStatus = optInteger(result, "httpStatus", "HttpStatus", "status", "Status");
        if (metadata.format == null) {
            String format = Json.optString(result, "format", "Format");
            if (!isBlank(format)) metadata.format = format;
        }
    }

    private static Integer optInteger(JsonObject object, String... keys) {
        JsonElement element = Json.optElement(object, keys);
        if (element == null) return null;
        try {
            return element.getAsInt();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void log(String message) {
        try {
            XpLog.log(message);
        } catch (Throwable ignored) {
        }
    }

    private static final class SpicyResponseMetadata {
        boolean packedPayload;
        Integer queryStatus;
        String format;
    }

    private static JsonObject findLyricsData(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        JsonObject direct = findDirectLyricsData(element);
        if (direct != null) return direct;
        return findBestLyricsData(element, null);
    }

    private static JsonObject findDirectLyricsData(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonArray queries = Json.optArray(element.getAsJsonObject(), "queries", "Queries");
        if (queries == null) return null;
        JsonObject best = null;
        int bestScore = Integer.MIN_VALUE;
        for (JsonElement queryElement : queries) {
            if (!queryElement.isJsonObject()) continue;
            JsonObject query = queryElement.getAsJsonObject();
            JsonObject result = Json.optObject(query, "result", "Result");
            if (result == null) continue;
            JsonObject data = Json.optObject(result, "data", "Data");
            JsonObject candidate = data == null ? findBestLyricsData(result, null) : findBestLyricsData(data, null);
            int score = lyricsDataScore(candidate);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    private static JsonObject findBestLyricsData(JsonElement element, JsonObject best) {
        if (element == null || element.isJsonNull()) return best;
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (lyricsDataScore(object) > lyricsDataScore(best)) {
                best = object;
            }
            for (String key : object.keySet()) {
                best = findBestLyricsData(object.get(key), best);
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                best = findBestLyricsData(child, best);
            }
        }
        return best;
    }

    private static int lyricsDataScore(JsonObject object) {
        if (object == null) return Integer.MIN_VALUE;
        String type = Json.optString(object, "Type", "type");
        int typeScore;
        if ("Syllable".equalsIgnoreCase(type)) typeScore = 300000;
        else if ("Line".equalsIgnoreCase(type)) typeScore = 200000;
        else if ("Static".equalsIgnoreCase(type)) typeScore = 100000;
        else return Integer.MIN_VALUE;

        int lineCount = 0;
        JsonArray lines = Json.optArray(object, "Lines", "lines", "Content", "content");
        if (lines != null) lineCount = lines.size();
        return typeScore + lineCount;
    }

    void finalizeParsedDocument(Context context, LyricsDocument doc) {
        if (finalizer != null) finalizer.finalizeParsedDocument(context, doc);
    }

    private static String providerLabelFromSource(String source, String type) {
        String value = safe(source).trim();
        if (value.isEmpty()) return "Apple Music";
        if ("spt".equalsIgnoreCase(value)) return "Spotify";
        if ("aml".equalsIgnoreCase(value)) return "Apple Music";
        if ("spl".equalsIgnoreCase(value)) return "Spicy Lyrics";
        if ("ldb".equalsIgnoreCase(value)) return "Local DB";
        return value;
    }

    private static boolean validCreditUrl(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return "https".equals(uri.getScheme()) && "spicylyrics.org".equals(uri.getHost())
                    && uri.getRawUserInfo() == null && uri.getPort() == -1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static long secondsToMs(double seconds) {
        return Math.max(0, Math.round(seconds * 1000d));
    }

    static long parseLongSafe(String value) {
        if (value == null) return 0;
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return "";
        for (String value : values) {
            if (!isBlank(value)) return value;
        }
        return "";
    }

    /** Join a SongWriters string array into a "A, B & C" credit line; "" if none. */
    private static String joinSongWriters(JsonArray array) {
        if (array == null || array.size() == 0) return "";
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (JsonElement el : array) {
            try {
                String name = el == null || el.isJsonNull() ? "" : el.getAsString().trim();
                if (!isBlank(name) && !names.contains(name)) names.add(name);
            } catch (Throwable ignored) {
            }
        }
        if (names.isEmpty()) return "";
        if (names.size() == 1) return names.get(0);
        String head = String.join(", ", names.subList(0, names.size() - 1));
        return head + " & " + names.get(names.size() - 1);
    }

    private static String joinSongWritersList(List<String> names) {
        if (names == null || names.isEmpty()) return "";
        if (names.size() == 1) return names.get(0);
        String head = String.join(", ", names.subList(0, names.size() - 1));
        return head + " & " + names.get(names.size() - 1);
    }

    // ---- Zero-DOM streaming cursor parser for Spicy lyrics payloads ------------------------

    private static final class StreamBailException extends RuntimeException {
        static final StreamBailException INSTANCE = new StreamBailException();
        private StreamBailException() {
            super(null, null, false, false);
        }
    }

    /**
     * Direct-index JSON cursor over the input {@code String}. Matches known field names via
     * {@code regionMatches} without allocating key Strings, parses decimal doubles directly into
     * primitives, and bails cleanly to the Gson DOM parser on any non-standard JSON syntax.
     */
    private static final class FastJsonCursor {
        private static final double[] POW10 = {
                1d, 1e1d, 1e2d, 1e3d, 1e4d, 1e5d, 1e6d, 1e7d, 1e8d, 1e9d
        };

        final String s;
        final int len;
        int pos;
        int keyStart;
        int keyEnd;
        double lastDouble;
        int lastInt;
        boolean lastBool;
        private final StringBuilder strBuf = new StringBuilder(64);

        FastJsonCursor(String s) {
            this.s = s;
            this.len = s.length();
        }

        void skipWs() {
            int p = pos;
            int n = len;
            String str = s;
            while (p < n) {
                char c = str.charAt(p);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    p++;
                } else {
                    break;
                }
            }
            pos = p;
        }

        char peekChar() {
            skipWs();
            return pos < len ? s.charAt(pos) : 0;
        }

        void beginObject() {
            skipWs();
            if (pos >= len || s.charAt(pos) != '{') throw StreamBailException.INSTANCE;
            pos++;
            skipWs();
        }

        boolean nextObjectField(boolean first) {
            skipWs();
            if (pos >= len) throw StreamBailException.INSTANCE;
            char c = s.charAt(pos);
            if (c == '}') {
                pos++;
                return false;
            }
            if (!first) {
                if (c != ',') throw StreamBailException.INSTANCE;
                pos++;
                skipWs();
            }
            readKey();
            return true;
        }

        void beginArray() {
            skipWs();
            if (pos >= len || s.charAt(pos) != '[') throw StreamBailException.INSTANCE;
            pos++;
            skipWs();
        }

        boolean nextArrayElement(boolean first) {
            skipWs();
            if (pos >= len) throw StreamBailException.INSTANCE;
            char c = s.charAt(pos);
            if (c == ']') {
                pos++;
                return false;
            }
            if (!first) {
                if (c != ',') throw StreamBailException.INSTANCE;
                pos++;
                skipWs();
            }
            return true;
        }

        private void readKey() {
            int p = pos;
            int n = len;
            String str = s;
            if (p >= n || str.charAt(p) != '"') throw StreamBailException.INSTANCE;
            p++;
            int start = p;
            while (p < n) {
                char c = str.charAt(p);
                if (c == '"') {
                    keyStart = start;
                    keyEnd = p;
                    pos = p + 1;
                    skipWs();
                    if (pos >= n || str.charAt(pos) != ':') throw StreamBailException.INSTANCE;
                    pos++;
                    skipWs();
                    return;
                }
                if (c == '\\' || c < 0x20) throw StreamBailException.INSTANCE;
                p++;
            }
            throw StreamBailException.INSTANCE;
        }

        boolean keyEquals(String literal) {
            int kl = keyEnd - keyStart;
            return kl == literal.length() && s.regionMatches(keyStart, literal, 0, kl);
        }

        /** Returns 0 if key matches {@code capLit}, 1 if lowercase-first match, -1 otherwise. */
        int keyPrioCap(String capLit) {
            int kl = keyEnd - keyStart;
            if (kl != capLit.length()) return -1;
            char first = s.charAt(keyStart);
            char capFirst = capLit.charAt(0);
            if (first == capFirst) {
                return s.regionMatches(keyStart + 1, capLit, 1, kl - 1) ? 0 : -1;
            }
            if (first == (char) (capFirst + 32)) {
                return s.regionMatches(keyStart + 1, capLit, 1, kl - 1) ? 1 : -1;
            }
            return -1;
        }

        /** Returns 0 if key matches {@code lowLit}, 1 if uppercase-first match, -1 otherwise. */
        int keyPrioLow(String lowLit) {
            int kl = keyEnd - keyStart;
            if (kl != lowLit.length()) return -1;
            char first = s.charAt(keyStart);
            char lowFirst = lowLit.charAt(0);
            if (first == lowFirst) {
                return s.regionMatches(keyStart + 1, lowLit, 1, kl - 1) ? 0 : -1;
            }
            if (first == (char) (lowFirst - 32)) {
                return s.regionMatches(keyStart + 1, lowLit, 1, kl - 1) ? 1 : -1;
            }
            return -1;
        }

        boolean keyIsSourceAlias() {
            int kl = keyEnd - keyStart;
            if (kl == 6) {
                return s.regionMatches(keyStart, "source", 0, 6)
                        || s.regionMatches(keyStart, "Source", 0, 6);
            }
            if (kl == 8) {
                return s.regionMatches(keyStart, "Provider", 0, 8)
                        || s.regionMatches(keyStart, "provider", 0, 8);
            }
            return false;
        }

        int keySourcePrio() {
            int kl = keyEnd - keyStart;
            if (kl == 6) {
                if (s.regionMatches(keyStart, "source", 0, 6)) return 0;
                if (s.regionMatches(keyStart, "Source", 0, 6)) return 1;
            } else if (kl == 8) {
                if (s.regionMatches(keyStart, "Provider", 0, 8)) return 2;
                if (s.regionMatches(keyStart, "provider", 0, 8)) return 3;
            }
            return -1;
        }

        String readString() {
            int p = pos;
            int n = len;
            String str = s;
            if (p >= n || str.charAt(p) != '"') throw StreamBailException.INSTANCE;
            p++;
            int start = p;
            while (p < n) {
                char c = str.charAt(p);
                if (c == '"') {
                    pos = p + 1;
                    return str.substring(start, p);
                }
                if (c == '\\') {
                    return readEscapedString(start, p);
                }
                if (c < 0x20) throw StreamBailException.INSTANCE;
                p++;
            }
            throw StreamBailException.INSTANCE;
        }

        private String readEscapedString(int start, int firstEsc) {
            String str = s;
            int n = len;
            StringBuilder out = strBuf;
            out.setLength(0);
            if (firstEsc > start) out.append(str, start, firstEsc);
            int p = firstEsc;
            while (p < n) {
                char c = str.charAt(p);
                if (c == '"') {
                    pos = p + 1;
                    return out.toString();
                }
                if (c == '\\') {
                    p++;
                    if (p >= n) throw StreamBailException.INSTANCE;
                    char esc = str.charAt(p++);
                    switch (esc) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u': {
                            if (p + 4 > n) throw StreamBailException.INSTANCE;
                            int code = (hexVal(str.charAt(p)) << 12)
                                    | (hexVal(str.charAt(p + 1)) << 8)
                                    | (hexVal(str.charAt(p + 2)) << 4)
                                    | hexVal(str.charAt(p + 3));
                            if (code < 0) throw StreamBailException.INSTANCE;
                            out.append((char) code);
                            p += 4;
                            break;
                        }
                        default:
                            throw StreamBailException.INSTANCE;
                    }
                } else {
                    if (c < 0x20) throw StreamBailException.INSTANCE;
                    out.append(c);
                    p++;
                }
            }
            throw StreamBailException.INSTANCE;
        }

        private static int hexVal(char c) {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return c - 'a' + 10;
            if (c >= 'A' && c <= 'F') return c - 'A' + 10;
            return -1;
        }

        void consumeNull() {
            expectLiteral("null");
        }

        private void expectLiteral(String lit) {
            int l = lit.length();
            if (pos + l > len || !s.regionMatches(pos, lit, 0, l)) throw StreamBailException.INSTANCE;
            pos += l;
        }

        String readOptString() {
            char c = peekChar();
            if (c == '"') return readString();
            if (c == 'n') { expectLiteral("null"); return null; }
            if (c == 't') { expectLiteral("true"); return "true"; }
            if (c == 'f') { expectLiteral("false"); return "false"; }
            if (c == '-' || (c >= '0' && c <= '9')) {
                int start = pos;
                scanNumberEnd();
                return s.substring(start, pos);
            }
            if (c == '{' || c == '[') {
                skipValue(0);
                return "";
            }
            throw StreamBailException.INSTANCE;
        }

        boolean readOptDouble() {
            char c = peekChar();
            if (c == 'n') { expectLiteral("null"); return false; }
            if (c == '-' || (c >= '0' && c <= '9')) {
                return parseNumberDirect();
            }
            if (c == '"') {
                String v = readString();
                try {
                    lastDouble = Double.parseDouble(v);
                    return true;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
            skipValue(0);
            return false;
        }

        private boolean parseNumberDirect() {
            String str = s;
            int n = len;
            int start = pos;
            int p = start;
            boolean neg = false;
            if (str.charAt(p) == '-') {
                neg = true;
                p++;
                if (p >= n) throw StreamBailException.INSTANCE;
            }
            long mantissa = 0L;
            int digits = 0;
            boolean leadingZero = p < n && str.charAt(p) == '0';
            while (p < n) {
                char c = str.charAt(p);
                if (c < '0' || c > '9') break;
                if (digits < 16) mantissa = mantissa * 10L + (c - '0');
                digits++;
                p++;
            }
            if (digits == 0 || (leadingZero && digits > 1)) throw StreamBailException.INSTANCE;
            int fracDigits = 0;
            if (p < n && str.charAt(p) == '.') {
                p++;
                while (p < n) {
                    char c = str.charAt(p);
                    if (c < '0' || c > '9') break;
                    if (digits < 16) mantissa = mantissa * 10L + (c - '0');
                    digits++;
                    fracDigits++;
                    p++;
                }
                if (fracDigits == 0) throw StreamBailException.INSTANCE;
            }
            boolean hasExp = false;
            if (p < n && (str.charAt(p) == 'e' || str.charAt(p) == 'E')) {
                hasExp = true;
                p++;
                if (p < n && (str.charAt(p) == '+' || str.charAt(p) == '-')) p++;
                int expStart = p;
                while (p < n) {
                    char c = str.charAt(p);
                    if (c < '0' || c > '9') break;
                    p++;
                }
                if (p == expStart) throw StreamBailException.INSTANCE;
            }
            pos = p;
            if (!hasExp && digits <= 15 && fracDigits < POW10.length) {
                double val = fracDigits == 0 ? (double) mantissa : (mantissa / POW10[fracDigits]);
                lastDouble = neg ? -val : val;
                return true;
            }
            try {
                lastDouble = Double.parseDouble(str.substring(start, p));
                return true;
            } catch (NumberFormatException ignored) {
                throw StreamBailException.INSTANCE;
            }
        }

        private void scanNumberEnd() {
            String str = s;
            int n = len;
            int p = pos;
            if (p < n && str.charAt(p) == '-') p++;
            int dStart = p;
            while (p < n && str.charAt(p) >= '0' && str.charAt(p) <= '9') p++;
            if (p == dStart) throw StreamBailException.INSTANCE;
            if (p < n && str.charAt(p) == '.') {
                p++;
                int fStart = p;
                while (p < n && str.charAt(p) >= '0' && str.charAt(p) <= '9') p++;
                if (p == fStart) throw StreamBailException.INSTANCE;
            }
            if (p < n && (str.charAt(p) == 'e' || str.charAt(p) == 'E')) {
                p++;
                if (p < n && (str.charAt(p) == '+' || str.charAt(p) == '-')) p++;
                int eStart = p;
                while (p < n && str.charAt(p) >= '0' && str.charAt(p) <= '9') p++;
                if (p == eStart) throw StreamBailException.INSTANCE;
            }
            pos = p;
        }

        boolean readOptInt() {
            char c = peekChar();
            if (c == 'n') { expectLiteral("null"); return false; }
            if (c == '-' || (c >= '0' && c <= '9')) {
                parseNumberDirect();
                lastInt = (int) lastDouble;
                return true;
            }
            if (c == '"') {
                String v = readString();
                try {
                    lastInt = Integer.parseInt(v);
                    return true;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
            skipValue(0);
            return false;
        }

        boolean readOptBoolean() {
            char c = peekChar();
            if (c == 't') { expectLiteral("true"); lastBool = true; return true; }
            if (c == 'f') { expectLiteral("false"); lastBool = false; return true; }
            if (c == 'n') { expectLiteral("null"); return false; }
            if (c == '"') { lastBool = Boolean.parseBoolean(readString()); return true; }
            skipValue(0);
            return false;
        }

        void skipValue() {
            skipValue(0);
        }

        private void skipValue(int depth) {
            if (depth > 64) throw StreamBailException.INSTANCE;
            char c = peekChar();
            if (c == '"') {
                skipString();
                return;
            }
            if (c == '{') {
                pos++;
                boolean first = true;
                while (true) {
                    skipWs();
                    if (pos >= len) throw StreamBailException.INSTANCE;
                    char next = s.charAt(pos);
                    if (next == '}') { pos++; return; }
                    if (!first) {
                        if (next != ',') throw StreamBailException.INSTANCE;
                        pos++;
                        skipWs();
                    }
                    first = false;
                    skipString();
                    skipWs();
                    if (pos >= len || s.charAt(pos) != ':') throw StreamBailException.INSTANCE;
                    pos++;
                    skipValue(depth + 1);
                }
            }
            if (c == '[') {
                pos++;
                boolean first = true;
                while (true) {
                    skipWs();
                    if (pos >= len) throw StreamBailException.INSTANCE;
                    char next = s.charAt(pos);
                    if (next == ']') { pos++; return; }
                    if (!first) {
                        if (next != ',') throw StreamBailException.INSTANCE;
                        pos++;
                    }
                    first = false;
                    skipValue(depth + 1);
                }
            }
            if (c == 't') { expectLiteral("true"); return; }
            if (c == 'f') { expectLiteral("false"); return; }
            if (c == 'n') { expectLiteral("null"); return; }
            if (c == '-' || (c >= '0' && c <= '9')) { scanNumberEnd(); return; }
            throw StreamBailException.INSTANCE;
        }

        private void skipString() {
            String str = s;
            int n = len;
            int p = pos;
            if (p >= n || str.charAt(p) != '"') throw StreamBailException.INSTANCE;
            p++;
            while (p < n) {
                char c = str.charAt(p++);
                if (c == '"') { pos = p; return; }
                if (c == '\\') {
                    if (p >= n) throw StreamBailException.INSTANCE;
                    char esc = str.charAt(p++);
                    if (esc == 'u') {
                        if (p + 4 > n) throw StreamBailException.INSTANCE;
                        p += 4;
                    }
                } else if (c < 0x20) {
                    throw StreamBailException.INSTANCE;
                }
            }
            throw StreamBailException.INSTANCE;
        }
    }

    private static final class StreamSecondary {
        String translit;
        int translitPrio = Integer.MAX_VALUE;
        String romanized;
        int romanizedPrio = Integer.MAX_VALUE;
        String translated;
        int translatedPrio = Integer.MAX_VALUE;
        String transLang;
        int transLangPrio = Integer.MAX_VALUE;
        boolean hasJapaneseReading;
        JapaneseReading japaneseReading;
        int jpPrio = Integer.MAX_VALUE;

        boolean readField(FastJsonCursor r) {
            int p;
            if ((p = r.keyPrioCap("TransliteratedText")) >= 0) return readTranslitPrio(r, p);
            if ((p = r.keyPrioCap("RomanizedText")) >= 0) return readRomPrio(r, p);
            if ((p = r.keyPrioCap("RomanisedText")) >= 0) return readRomPrio(r, p + 2);
            if ((p = r.keyPrioCap("ProviderTranslatedText")) >= 0) return readTransPrio(r, p);
            if ((p = r.keyPrioCap("TranslatedText")) >= 0) return readTransPrio(r, p + 2);
            if ((p = r.keyPrioCap("Translation")) >= 0) return readTransPrio(r, p + 4);
            if ((p = r.keyPrioCap("ProviderTranslationLanguage")) >= 0) return readLangPrio(r, p);
            if ((p = r.keyPrioCap("TranslatedTextLanguage")) >= 0) return readLangPrio(r, p + 2);
            if ((p = r.keyPrioCap("TranslationLanguage")) >= 0) return readLangPrio(r, p + 4);
            if ((p = r.keyPrioCap("JapaneseReading")) >= 0) {
                char c = r.peekChar();
                if (c == 'n') {
                    r.consumeNull();
                    return true;
                }
                if (c != '{') {
                    r.skipValue();
                    return true;
                }
                JapaneseReading parsed = readJapaneseReadingRawStream(r);
                if (p <= jpPrio) {
                    jpPrio = p;
                    japaneseReading = parsed;
                    hasJapaneseReading = true;
                }
                return true;
            }
            return false;
        }

        private boolean readTranslitPrio(FastJsonCursor r, int prio) {
            String v = r.readOptString();
            if (v != null && prio <= translitPrio) {
                translitPrio = prio;
                translit = v;
            }
            return true;
        }

        private boolean readRomPrio(FastJsonCursor r, int prio) {
            String v = r.readOptString();
            if (v != null && prio <= romanizedPrio) {
                romanizedPrio = prio;
                romanized = v;
            }
            return true;
        }

        private boolean readTransPrio(FastJsonCursor r, int prio) {
            String v = r.readOptString();
            if (v != null && prio <= translatedPrio) {
                translatedPrio = prio;
                translated = v;
            }
            return true;
        }

        private boolean readLangPrio(FastJsonCursor r, int prio) {
            String v = r.readOptString();
            if (v != null && prio <= transLangPrio) {
                transLangPrio = prio;
                transLang = v;
            }
            return true;
        }

        void applyTextOnly(LyricsLine line) {
            String providerRomanized = cleanInvisibles(firstNonBlank(
                    translit == null ? "" : translit,
                    romanized == null ? "" : romanized));
            if (SpicyTextDetection.allowsProviderTransliteration(line.text, providerRomanized)) {
                line.romanizedText = providerRomanized;
            }
            String tr = cleanInvisibles(translated == null ? "" : translated);
            String lang = cleanInvisibles(transLang == null ? "" : transLang);
            captureProviderTranslation(line, tr, lang);
        }

        void applyAll(LyricsLine line) {
            applyTextOnly(line);
            JapaneseReading jr = hasJapaneseReading ? resolveRawJapaneseReading(japaneseReading, line.text) : null;
            line.japaneseReading = SpicyJapaneseChineseProcessor.finalizeParsedJapaneseReading(jr, line.text);
            if (line.japaneseReading != null && !line.japaneseReading.groups.isEmpty()
                    && !isBlank(line.japaneseReading.romaji)) {
                line.romanizedText = line.japaneseReading.romaji;
            }
        }
    }

    private static final class RawSyllable {
        String text;
        int textPrio = Integer.MAX_VALUE;
        double startTime;
        boolean hasStart;
        int startPrio = Integer.MAX_VALUE;
        double endTime;
        boolean hasEnd;
        int endPrio = Integer.MAX_VALUE;
        Boolean partOfWord;
        int powPrio = Integer.MAX_VALUE;
        String translit;
        int translitPrio = Integer.MAX_VALUE;
        String romanized;
        int romanizedPrio = Integer.MAX_VALUE;
        String translated;
        int translatedPrio = Integer.MAX_VALUE;

        void reset() {
            text = null;
            textPrio = Integer.MAX_VALUE;
            startTime = 0d;
            hasStart = false;
            startPrio = Integer.MAX_VALUE;
            endTime = 0d;
            hasEnd = false;
            endPrio = Integer.MAX_VALUE;
            partOfWord = null;
            powPrio = Integer.MAX_VALUE;
            translit = null;
            translitPrio = Integer.MAX_VALUE;
            romanized = null;
            romanizedPrio = Integer.MAX_VALUE;
            translated = null;
            translatedPrio = Integer.MAX_VALUE;
        }
    }

    /** Per-call scratch pool of {@link RawSyllable} instances to avoid allocating one per syllable. */
    private static final class RawSyllablePool {
        final ArrayList<RawSyllable> pool = new ArrayList<>(16);
        int used;

        void reset() {
            used = 0;
        }

        RawSyllable acquire() {
            if (used < pool.size()) {
                RawSyllable s = pool.get(used++);
                s.reset();
                return s;
            }
            RawSyllable s = new RawSyllable();
            pool.add(s);
            used++;
            return s;
        }
    }

    private static final class StreamLead {
        String text;
        int textPrio = Integer.MAX_VALUE;
        double startTime;
        boolean hasStart;
        int startPrio = Integer.MAX_VALUE;
        double endTime;
        boolean hasEnd;
        int endPrio = Integer.MAX_VALUE;
        final ArrayList<RawSyllable> syllables = new ArrayList<>(16);
        boolean hasSyllables;
        boolean hasAnySecondary;
        int sylPrio = Integer.MAX_VALUE;
        StreamSecondary secondary;

        void reset() {
            text = null;
            textPrio = Integer.MAX_VALUE;
            startTime = 0d;
            hasStart = false;
            startPrio = Integer.MAX_VALUE;
            endTime = 0d;
            hasEnd = false;
            endPrio = Integer.MAX_VALUE;
            syllables.clear();
            hasSyllables = false;
            hasAnySecondary = false;
            sylPrio = Integer.MAX_VALUE;
            secondary = null;
        }

        StreamSecondary sec() {
            if (secondary == null) secondary = new StreamSecondary();
            return secondary;
        }
    }

    private LyricsDocument tryParseSpicyStreaming(Context context, SpotifyTrack track, String raw, boolean fromCache) {
        try {
            FastJsonCursor r = new FastJsonCursor(raw);
            if (r.peekChar() != '{') return null;

            SpicyResponseMetadata metadata = new SpicyResponseMetadata();
            boolean noticePresent = false;
            LyricsDocument doc = new LyricsDocument();
            doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
            doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
            doc.fetchSource = fromCache ? "apple_music_cache" : "apple_music";
            doc.spicyPoisoned = false;
            doc.spicyQualityReason = null;

            r.beginObject();
            boolean sawQueries = false;
            boolean sawDirectField = false;
            boolean parsedData = false;
            String[] envelopeSource = new String[]{""};
            DirectDataState directState = null;

            for (boolean first = true; r.nextObjectField(first); first = false) {
                if (r.keyEquals("queries")) {
                    if (sawDirectField || sawQueries) throw StreamBailException.INSTANCE;
                    sawQueries = true;
                    if (r.peekChar() != '[') throw StreamBailException.INSTANCE;
                    r.beginArray();
                    boolean sawOp0 = false;
                    for (boolean qFirst = true; r.nextArrayElement(qFirst); qFirst = false) {
                        if (r.peekChar() != '{') {
                            r.skipValue();
                            continue;
                        }
                        r.beginObject();
                        boolean isOp0 = false;
                        boolean skippedResult = false;
                        for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                            if (r.keyEquals("_notice")) {
                                noticePresent = true;
                                r.skipValue();
                            } else if (r.keyEquals("operationId")) {
                                if (r.peekChar() == '"') {
                                    if ("0".equals(r.readString())) {
                                        if (skippedResult) throw StreamBailException.INSTANCE;
                                        isOp0 = true;
                                    }
                                } else {
                                    r.skipValue();
                                }
                            } else if (r.keyEquals("result")) {
                                if (!isOp0) {
                                    skippedResult = true;
                                    r.skipValue();
                                } else {
                                    if (sawOp0 || r.peekChar() != '{') {
                                        throw StreamBailException.INSTANCE;
                                    }
                                    sawOp0 = true;
                                    parsedData = readQueryResultStream(r, doc, metadata, envelopeSource);
                                    if (!parsedData) throw StreamBailException.INSTANCE;
                                }
                            } else {
                                r.skipValue();
                            }
                        }
                    }
                } else {
                    if (sawQueries) {
                        r.skipValue();
                        continue;
                    }
                    sawDirectField = true;
                    if (directState == null) directState = new DirectDataState();
                    readLyricsDataField(r, directState, doc, envelopeSource);
                }
            }
            if (r.peekChar() != 0) return null;

            if (sawQueries) {
                if (!parsedData) return null;
            } else {
                if (directState == null || !finalizeDirectData(directState, doc, envelopeSource[0])) {
                    return null;
                }
            }
            doc.spicyPackedPayload = metadata.packedPayload;
            doc.spicyEnvelopeNoticePresent = noticePresent;
            doc.spicyQueryStatus = metadata.queryStatus != null ? metadata.queryStatus : 200;
            doc.spicyFormat = metadata.format == null ? "" : metadata.format;
            finalizeParsedDocument(context, doc);
            return doc;
        } catch (StreamBailException ignored) {
            return null;
        } catch (IllegalStateException e) {
            // Preserve exact DOM exception behavior by falling back on parse/type errors.
            return null;
        }
    }

    private boolean readQueryResultStream(FastJsonCursor r, LyricsDocument doc,
                                          SpicyResponseMetadata metadata,
                                          String[] fallbackSource) {
        r.beginObject();
        int statusPrio = Integer.MAX_VALUE;
        int formatPrio = Integer.MAX_VALUE;
        int dataPrio = Integer.MAX_VALUE;
        boolean parsedData = false;
        for (boolean first = true; r.nextObjectField(first); first = false) {
            int p;
            if ((p = r.keyPrioLow("httpStatus")) >= 0) {
                if (r.readOptInt() && p <= statusPrio) {
                    statusPrio = p;
                    metadata.queryStatus = r.lastInt;
                }
            } else if ((p = r.keyPrioLow("status")) >= 0) {
                int prio = p + 2;
                if (r.readOptInt() && prio <= statusPrio) {
                    statusPrio = prio;
                    metadata.queryStatus = r.lastInt;
                }
            } else if ((p = r.keyPrioLow("format")) >= 0) {
                String val = r.readOptString();
                if (val != null && !isBlank(val) && p <= formatPrio) {
                    formatPrio = p;
                    metadata.format = val;
                }
            } else if (r.keyIsSourceAlias()) {
                String val = r.readOptString();
                if (val != null && !isBlank(val) && isBlank(fallbackSource[0])) {
                    fallbackSource[0] = val;
                }
            } else if ((p = r.keyPrioLow("data")) >= 0) {
                if (r.peekChar() != '{' || parsedData || p > dataPrio) {
                    throw StreamBailException.INSTANCE;
                }
                dataPrio = p;
                DirectDataState state = new DirectDataState();
                r.beginObject();
                for (boolean df = true; r.nextObjectField(df); df = false) {
                    readLyricsDataField(r, state, doc, fallbackSource);
                }
                if (!finalizeDirectData(state, doc, fallbackSource[0])) {
                    throw StreamBailException.INSTANCE;
                }
                parsedData = true;
            } else {
                char t = r.peekChar();
                if (t == '{' || t == '[') throw StreamBailException.INSTANCE;
                r.skipValue();
            }
        }
        return parsedData;
    }

    private static final class DirectDataState {
        String type;
        int typePrio = Integer.MAX_VALUE;
        String language;
        int langPrio = Integer.MAX_VALUE;
        double startTime;
        int startPrio = Integer.MAX_VALUE;
        String source;
        int sourcePrio = Integer.MAX_VALUE;
        List<String> songWriters;
        int writersPrio = Integer.MAX_VALUE;
        int candidateLines;
        boolean parsedContent;
        boolean parsedLines;
    }

    private void readLyricsDataField(FastJsonCursor r, DirectDataState state,
                                     LyricsDocument doc, String[] fallbackSource) {
        int p;
        if ((p = r.keyPrioCap("Type")) >= 0) {
            String v = r.readOptString();
            if (v != null && p <= state.typePrio) {
                if (state.parsedContent || state.parsedLines) throw StreamBailException.INSTANCE;
                state.typePrio = p;
                state.type = v;
            }
            return;
        }
        if ((p = r.keyPrioCap("Language")) >= 0) {
            String v = r.readOptString();
            if (v != null && p <= state.langPrio) {
                state.langPrio = p;
                state.language = v;
            }
            return;
        }
        if ((p = r.keyPrioCap("StartTime")) >= 0) {
            if (r.readOptDouble() && p <= state.startPrio) {
                state.startPrio = p;
                state.startTime = r.lastDouble;
            }
            return;
        }
        if ((p = r.keySourcePrio()) >= 0) {
            String v = r.readOptString();
            if (v != null && p <= state.sourcePrio) {
                state.sourcePrio = p;
                state.source = v;
            }
            return;
        }
        if ((p = r.keyPrioCap("SongWriters")) >= 0 || (r.keyEquals("Writers") && (p = 2) >= 0)) {
            char c = r.peekChar();
            if (c == 'n') { r.consumeNull(); return; }
            if (c != '[') { r.skipValue(); return; }
            List<String> writers = readSongWritersStream(r);
            if (p <= state.writersPrio) {
                state.writersPrio = p;
                state.songWriters = writers;
            }
            return;
        }
        if (r.keyPrioCap("Content") >= 0) {
            if (state.type == null || state.parsedContent) throw StreamBailException.INSTANCE;
            char c = r.peekChar();
            if (c == 'n') { r.consumeNull(); return; }
            if (c != '[') throw StreamBailException.INSTANCE;
            state.parsedContent = true;
            if ("Syllable".equalsIgnoreCase(state.type)) {
                state.candidateLines = streamParseSyllableArray(r, doc, fallbackSource);
            } else if ("Line".equalsIgnoreCase(state.type)) {
                state.candidateLines = streamParseLineArray(r, doc, fallbackSource);
            } else {
                throw StreamBailException.INSTANCE;
            }
            return;
        }
        if (r.keyPrioCap("Lines") >= 0) {
            if (state.type == null || state.parsedLines) throw StreamBailException.INSTANCE;
            char c = r.peekChar();
            if (c == 'n') { r.consumeNull(); return; }
            if (c != '[') throw StreamBailException.INSTANCE;
            state.parsedLines = true;
            if ("Static".equalsIgnoreCase(state.type)) {
                state.candidateLines = streamParseStaticArray(r, doc, fallbackSource);
            } else {
                throw StreamBailException.INSTANCE;
            }
            return;
        }
        char t = r.peekChar();
        if (t == '{' || t == '[') throw StreamBailException.INSTANCE;
        r.skipValue();
    }

    private boolean finalizeDirectData(DirectDataState state, LyricsDocument doc, String fallbackSource) {
        if (state.type == null) return false;
        if (!"Static".equalsIgnoreCase(state.type)
                && !"Line".equalsIgnoreCase(state.type)
                && !"Syllable".equalsIgnoreCase(state.type)) {
            return false;
        }
        doc.type = state.type;
        doc.language = state.language == null ? "" : state.language;
        doc.startTimeMs = secondsToMs(state.startTime);
        doc.provider = providerLabelFromSource(firstNonBlank(
                state.source == null ? "" : state.source, fallbackSource), state.type);
        doc.songWriters = joinSongWritersList(state.songWriters);
        log(TAG + " spicy parse selected type=" + state.type + " candidateLines=" + state.candidateLines);
        return true;
    }

    private static List<String> readSongWritersStream(FastJsonCursor r) {
        ArrayList<String> names = new ArrayList<>();
        r.beginArray();
        for (boolean first = true; r.nextArrayElement(first); first = false) {
            String s = r.readOptString();
            if (s != null) {
                String trimmed = s.trim();
                if (!isBlank(trimmed) && !names.contains(trimmed)) names.add(trimmed);
            }
        }
        return names;
    }

    private int streamParseStaticArray(FastJsonCursor r, LyricsDocument doc, String[] fallbackSource) {
        int count = 0;
        long cursor = 0;
        r.beginArray();
        for (boolean elFirst = true; r.nextArrayElement(elFirst); elFirst = false) {
            count++;
            if (r.peekChar() != '{') {
                r.skipValue();
                continue;
            }
            r.beginObject();
            String textRaw = "";
            int textPrio = Integer.MAX_VALUE;
            StreamSecondary sec = null;
            for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                int p = r.keyPrioCap("Text");
                if (p >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= textPrio) {
                        textPrio = p;
                        textRaw = v;
                    }
                } else {
                    if (sec == null) sec = new StreamSecondary();
                    if (!sec.readField(r)) {
                        maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                    }
                }
            }
            String text = cleanInvisibles(textRaw);
            if (isBlank(text)) continue;
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = cursor;
            line.endMs = cursor + 3500;
            cursor += 3500;
            if (sec != null) sec.applyAll(line);
            else applyEmptySecondary(line);
            doc.lines.add(line);
        }
        return count;
    }

    private int streamParseLineArray(FastJsonCursor r, LyricsDocument doc, String[] fallbackSource) {
        int count = 0;
        r.beginArray();
        for (boolean elFirst = true; r.nextArrayElement(elFirst); elFirst = false) {
            count++;
            if (r.peekChar() != '{') {
                r.skipValue();
                continue;
            }
            r.beginObject();
            String type = null;
            int typePrio = Integer.MAX_VALUE;
            String textRaw = "";
            int textPrio = Integer.MAX_VALUE;
            double startSec = 0d;
            int startPrio = Integer.MAX_VALUE;
            double endSec = 0d;
            int endPrio = Integer.MAX_VALUE;
            boolean oppositeAligned = false;
            int oppPrio = Integer.MAX_VALUE;
            StreamSecondary sec = null;
            for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                int p;
                if ((p = r.keyPrioCap("Type")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= typePrio) { typePrio = p; type = v; }
                } else if ((p = r.keyPrioCap("Text")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= textPrio) { textPrio = p; textRaw = v; }
                } else if ((p = r.keyPrioCap("StartTime")) >= 0) {
                    if (r.readOptDouble() && p <= startPrio) { startPrio = p; startSec = r.lastDouble; }
                } else if ((p = r.keyPrioCap("EndTime")) >= 0) {
                    if (r.readOptDouble() && p <= endPrio) { endPrio = p; endSec = r.lastDouble; }
                } else if ((p = r.keyPrioCap("OppositeAligned")) >= 0) {
                    if (r.readOptBoolean() && p <= oppPrio) { oppPrio = p; oppositeAligned = r.lastBool; }
                } else {
                    if (sec == null) sec = new StreamSecondary();
                    if (!sec.readField(r)) {
                        maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                    }
                }
            }
            if (type == null || type.isEmpty() || "Vocal".equalsIgnoreCase(type)) {
                String text = cleanInvisibles(textRaw);
                if (isBlank(text)) continue;
                LyricsLine line = new LyricsLine();
                line.text = text;
                line.startMs = secondsToMs(startSec);
                line.endMs = secondsToMs(endSec);
                line.oppositeAligned = oppositeAligned;
                if (sec != null) sec.applyAll(line);
                else applyEmptySecondary(line);
                doc.lines.add(line);
            } else if ("Interlude".equalsIgnoreCase(type)) {
                LyricsLine line = new LyricsLine();
                line.text = "♪";
                line.interlude = true;
                line.startMs = secondsToMs(startSec);
                line.endMs = secondsToMs(endSec);
                doc.lines.add(line);
            }
        }
        return count;
    }

    private int streamParseSyllableArray(FastJsonCursor r, LyricsDocument doc, String[] fallbackSource) {
        int count = 0;
        StreamLead reusableLead = new StreamLead();
        RawSyllablePool leadPool = new RawSyllablePool();
        RawSyllablePool bgPool = null;
        ArrayList<RawSyllable> bgSylScratch = null;
        r.beginArray();
        for (boolean elFirst = true; r.nextArrayElement(elFirst); elFirst = false) {
            count++;
            if (r.peekChar() != '{') {
                r.skipValue();
                continue;
            }
            r.beginObject();
            String type = null;
            int typePrio = Integer.MAX_VALUE;
            String itemText = "";
            int itemTextPrio = Integer.MAX_VALUE;
            double itemStart = 0d;
            int itemStartPrio = Integer.MAX_VALUE;
            double itemEnd = 0d;
            int itemEndPrio = Integer.MAX_VALUE;
            boolean oppositeAligned = false;
            int oppPrio = Integer.MAX_VALUE;
            boolean hasLead = false;
            int leadPrio = Integer.MAX_VALUE;
            List<BackgroundLine> backgrounds = null;
            int bgPrio = Integer.MAX_VALUE;
            StreamSecondary itemSec = null;

            for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                int p;
                if ((p = r.keyPrioCap("Lead")) >= 0) {
                    char c = r.peekChar();
                    if (c == 'n') {
                        r.consumeNull();
                    } else if (c != '{') {
                        r.skipValue();
                    } else if (p <= leadPrio) {
                        leadPrio = p;
                        reusableLead.reset();
                        leadPool.reset();
                        readLeadStream(r, reusableLead, leadPool, fallbackSource);
                        hasLead = true;
                    } else {
                        r.skipValue();
                    }
                } else if ((p = r.keyPrioCap("Type")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= typePrio) { typePrio = p; type = v; }
                } else if ((p = r.keyPrioCap("OppositeAligned")) >= 0) {
                    if (r.readOptBoolean() && p <= oppPrio) { oppPrio = p; oppositeAligned = r.lastBool; }
                } else if ((p = r.keyPrioCap("Background")) >= 0) {
                    char c = r.peekChar();
                    if (c == 'n') {
                        r.consumeNull();
                    } else if (c != '[') {
                        r.skipValue();
                    } else {
                        if (bgPool == null) {
                            bgPool = new RawSyllablePool();
                            bgSylScratch = new ArrayList<>(12);
                        }
                        List<BackgroundLine> parsedBg = readBackgroundsStream(r, bgPool, bgSylScratch, fallbackSource);
                        if (p <= bgPrio) {
                            bgPrio = p;
                            backgrounds = parsedBg;
                        }
                    }
                } else if ((p = r.keyPrioCap("Text")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= itemTextPrio) { itemTextPrio = p; itemText = v; }
                } else if ((p = r.keyPrioCap("StartTime")) >= 0) {
                    if (r.readOptDouble() && p <= itemStartPrio) { itemStartPrio = p; itemStart = r.lastDouble; }
                } else if ((p = r.keyPrioCap("EndTime")) >= 0) {
                    if (r.readOptDouble() && p <= itemEndPrio) { itemEndPrio = p; itemEnd = r.lastDouble; }
                } else {
                    if (itemSec == null) itemSec = new StreamSecondary();
                    if (!itemSec.readField(r)) {
                        maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                    }
                }
            }

            if (type != null && !type.isEmpty() && !"Vocal".equalsIgnoreCase(type)) continue;
            if (!hasLead) continue;
            String providerLineText = cleanInvisibles(firstNonBlank(
                    reusableLead.text == null ? "" : reusableLead.text, itemText));
            long lineStartMs = secondsToMs(reusableLead.hasStart ? reusableLead.startTime : itemStart);
            long lineEndMs = secondsToMs(reusableLead.hasEnd ? reusableLead.endTime : itemEnd);
            ParsedSyllableLine parsed = buildSyllableLineFromRaw(
                    reusableLead.hasSyllables ? reusableLead.syllables : null,
                    providerLineText, lineStartMs, lineEndMs);
            if (parsed == null || isBlank(parsed.text)) continue;

            LyricsLine line = new LyricsLine();
            line.text = parsed.text;
            line.startMs = lineStartMs;
            line.endMs = lineEndMs;
            line.oppositeAligned = oppositeAligned;
            line.syllables = parsed.segments;

            if (reusableLead.hasAnySecondary) {
                String transliterated = joinRawSecondarySyllables(reusableLead.syllables, line.syllables, 0);
                if (SpicyTextDetection.allowsProviderTransliteration(line.text, transliterated)) {
                    line.romanizedText = transliterated;
                }
                String translated = joinRawSecondarySyllables(reusableLead.syllables, line.syllables, 3);
                String leadTransLang = reusableLead.secondary == null ? "" : cleanInvisibles(safe(reusableLead.secondary.transLang));
                captureProviderTranslation(line, translated, leadTransLang);
            }
            line.backgroundLines = backgrounds == null ? new ArrayList<>() : backgrounds;

            if (reusableLead.secondary != null) {
                if (reusableLead.secondary.hasJapaneseReading) reusableLead.secondary.applyAll(line);
                else reusableLead.secondary.applyTextOnly(line);
            }
            if (itemSec != null) {
                itemSec.applyAll(line);
            } else {
                applyEmptySecondary(line);
            }
            doc.lines.add(line);
        }
        return count;
    }

    private static void applyEmptySecondary(LyricsLine line) {
        line.japaneseReading = SpicyJapaneseChineseProcessor.finalizeParsedJapaneseReading(null, line.text);
        if (line.japaneseReading != null && !line.japaneseReading.groups.isEmpty()
                && !isBlank(line.japaneseReading.romaji)) {
            line.romanizedText = line.japaneseReading.romaji;
        }
    }

    private static void readLeadStream(FastJsonCursor r, StreamLead lead, RawSyllablePool pool,
                                       String[] fallbackSource) {
        r.beginObject();
        for (boolean first = true; r.nextObjectField(first); first = false) {
            int p;
            if ((p = r.keyPrioCap("Syllables")) >= 0) {
                char c = r.peekChar();
                if (c == 'n') {
                    r.consumeNull();
                } else if (c != '[') {
                    r.skipValue();
                } else if (p <= lead.sylPrio) {
                    lead.sylPrio = p;
                    lead.syllables.clear();
                    pool.reset();
                    lead.hasAnySecondary = readSyllablesStream(r, lead.syllables, pool, fallbackSource);
                    lead.hasSyllables = true;
                } else {
                    r.skipValue();
                }
            } else if ((p = r.keyPrioCap("StartTime")) >= 0) {
                if (r.readOptDouble() && p <= lead.startPrio) {
                    lead.startPrio = p;
                    lead.startTime = r.lastDouble;
                    lead.hasStart = true;
                }
            } else if ((p = r.keyPrioCap("EndTime")) >= 0) {
                if (r.readOptDouble() && p <= lead.endPrio) {
                    lead.endPrio = p;
                    lead.endTime = r.lastDouble;
                    lead.hasEnd = true;
                }
            } else if ((p = r.keyPrioCap("Text")) >= 0) {
                String v = r.readOptString();
                if (v != null && p <= lead.textPrio) { lead.textPrio = p; lead.text = v; }
            } else {
                if (!lead.sec().readField(r)) {
                    maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                }
            }
        }
    }

    private static List<BackgroundLine> readBackgroundsStream(FastJsonCursor r, RawSyllablePool pool,
                                                              ArrayList<RawSyllable> sylScratch,
                                                              String[] fallbackSource) {
        ArrayList<BackgroundLine> out = new ArrayList<>(2);
        r.beginArray();
        for (boolean elFirst = true; r.nextArrayElement(elFirst); elFirst = false) {
            if (r.peekChar() != '{') {
                r.skipValue();
                continue;
            }
            r.beginObject();
            String text = "";
            int textPrio = Integer.MAX_VALUE;
            double startSec = 0d;
            int startPrio = Integer.MAX_VALUE;
            double endSec = 0d;
            boolean hasEnd = false;
            int endPrio = Integer.MAX_VALUE;
            boolean hasSyllables = false;
            boolean hasAnySecondary = false;
            int sylPrio = Integer.MAX_VALUE;
            StreamSecondary sec = null;
            sylScratch.clear();

            for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                int p;
                if ((p = r.keyPrioCap("Syllables")) >= 0) {
                    char c = r.peekChar();
                    if (c == 'n') {
                        r.consumeNull();
                    } else if (c != '[') {
                        r.skipValue();
                    } else if (p <= sylPrio) {
                        sylPrio = p;
                        sylScratch.clear();
                        pool.reset();
                        hasAnySecondary = readSyllablesStream(r, sylScratch, pool, fallbackSource);
                        hasSyllables = true;
                    } else {
                        r.skipValue();
                    }
                } else if ((p = r.keyPrioCap("StartTime")) >= 0) {
                    if (r.readOptDouble() && p <= startPrio) { startPrio = p; startSec = r.lastDouble; }
                } else if ((p = r.keyPrioCap("EndTime")) >= 0) {
                    if (r.readOptDouble() && p <= endPrio) { endPrio = p; endSec = r.lastDouble; hasEnd = true; }
                } else if ((p = r.keyPrioCap("Text")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= textPrio) { textPrio = p; text = v; }
                } else {
                    if (sec == null) sec = new StreamSecondary();
                    if (!sec.readField(r)) {
                        maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                    }
                }
            }

            if (!hasSyllables || sylScratch.isEmpty()) continue;
            BackgroundLine line = new BackgroundLine();
            line.startMs = secondsToMs(startSec);
            line.endMs = hasEnd ? secondsToMs(endSec) : line.startMs;
            ParsedSyllableLine parsed = buildSyllableLineFromRaw(
                    sylScratch, text, line.startMs, line.endMs);
            if (parsed == null) continue;
            line.syllables = parsed.segments;
            line.text = parsed.text;
            String bgDirectRom = sec == null ? "" : firstNonBlank(
                    sec.translit == null ? "" : sec.translit,
                    sec.romanized == null ? "" : sec.romanized);
            String bgRomanized = cleanInvisibles(hasAnySecondary
                    ? firstNonBlank(bgDirectRom,
                            joinRawSecondarySyllables(sylScratch, line.syllables, 1),
                            joinRawSecondarySyllables(sylScratch, line.syllables, 2))
                    : bgDirectRom);
            if (SpicyTextDetection.allowsProviderTransliteration(line.text, bgRomanized)) {
                line.romanizedText = bgRomanized;
            }
            String bgDirectTrans = sec == null ? "" : cleanInvisibles(sec.translated == null ? "" : sec.translated);
            line.providerTranslatedText = hasAnySecondary
                    ? firstNonBlank(bgDirectTrans, joinRawSecondarySyllables(sylScratch, line.syllables, 3))
                    : bgDirectTrans;
            line.providerTranslationLanguage = sec == null ? "" : cleanInvisibles(safe(sec.transLang));
            out.add(line);
        }
        return out;
    }

    private static boolean readSyllablesStream(FastJsonCursor r, ArrayList<RawSyllable> out,
                                               RawSyllablePool pool, String[] fallbackSource) {
        boolean hasAnySecondary = false;
        r.beginArray();
        for (boolean elFirst = true; r.nextArrayElement(elFirst); elFirst = false) {
            if (r.peekChar() != '{') {
                r.skipValue();
                out.add(null);
                continue;
            }
            RawSyllable s = pool.acquire();
            r.beginObject();
            for (boolean fFirst = true; r.nextObjectField(fFirst); fFirst = false) {
                int p;
                if ((p = r.keyPrioCap("Text")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= s.textPrio) { s.textPrio = p; s.text = v; }
                } else if ((p = r.keyPrioCap("StartTime")) >= 0) {
                    if (r.readOptDouble() && p <= s.startPrio) {
                        s.startPrio = p; s.startTime = r.lastDouble; s.hasStart = true;
                    }
                } else if ((p = r.keyPrioCap("EndTime")) >= 0) {
                    if (r.readOptDouble() && p <= s.endPrio) {
                        s.endPrio = p; s.endTime = r.lastDouble; s.hasEnd = true;
                    }
                } else if ((p = r.keyPrioCap("IsPartOfWord")) >= 0) {
                    if (r.readOptBoolean() && p <= s.powPrio) { s.powPrio = p; s.partOfWord = r.lastBool; }
                } else if ((p = r.keyPrioCap("TransliteratedText")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= s.translitPrio) {
                        s.translitPrio = p; s.translit = v;
                        if (!v.isEmpty()) hasAnySecondary = true;
                    }
                } else if ((p = r.keyPrioCap("RomanizedText")) >= 0) {
                    String v = r.readOptString();
                    if (v != null && p <= s.romanizedPrio) {
                        s.romanizedPrio = p; s.romanized = v;
                        if (!v.isEmpty()) hasAnySecondary = true;
                    }
                } else if ((p = r.keyPrioCap("ProviderTranslatedText")) >= 0
                        || ((p = r.keyPrioCap("TranslatedText")) >= 0 && (p += 2) >= 0)
                        || ((p = r.keyPrioCap("Translation")) >= 0 && (p += 4) >= 0)) {
                    String v = r.readOptString();
                    if (v != null && p <= s.translatedPrio) {
                        s.translatedPrio = p; s.translated = v;
                        if (!v.isEmpty()) hasAnySecondary = true;
                    }
                } else {
                    maybeCaptureFallbackSourceOrSkip(r, fallbackSource);
                }
            }
            out.add(s);
        }
        return hasAnySecondary;
    }

    private static ParsedSyllableLine buildSyllableLineFromRaw(List<RawSyllable> syllables, String providerLine,
                                                               long lineStartMs, long lineEndMs) {
        if (syllables == null || syllables.isEmpty()) return null;
        int count = syllables.size();
        ArrayList<SyllableSegment> segments = new ArrayList<>(count);
        long fallbackDuration = Math.max(1, lineEndMs - lineStartMs);
        long fallbackStep = Math.max(1, fallbackDuration / Math.max(1, count));
        boolean allFastNfkc = isFastNfkcIdentity(providerLine);
        boolean hasWordContinuation = false;
        for (int i = 0; i < count; i++) {
            RawSyllable syllable = syllables.get(i);
            if (syllable == null) continue;
            String rawText = cleanSyllableTextPreserveEdges(syllable.text);
            if (isBlank(rawText)) continue;
            String text = rawText.trim();
            if (text.isEmpty()) continue;
            if (allFastNfkc && !isFastNfkcIdentity(rawText)) allFastNfkc = false;
            if (Boolean.TRUE.equals(syllable.partOfWord)) hasWordContinuation = true;
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = smallIntString(i);
            seg.text = text;
            seg.sourceText = rawText;
            seg.providerPartOfWord = syllable.partOfWord;
            long fallbackStart = lineStartMs + fallbackStep * i;
            long fallbackEnd = i == count - 1 ? lineEndMs : fallbackStart + fallbackStep;
            seg.startMs = syllable.hasStart ? secondsToMs(syllable.startTime) : Math.max(0, fallbackStart);
            seg.endMs = syllable.hasEnd ? secondsToMs(syllable.endTime) : Math.max(0, fallbackEnd);
            if (seg.endMs <= seg.startMs) seg.endMs = Math.min(lineEndMs, seg.startMs + fallbackStep);
            if (seg.endMs <= seg.startMs) seg.endMs = seg.startMs + 1;
            seg.totalMs = Math.max(0, seg.endMs - seg.startMs);
            segments.add(seg);
        }
        if (segments.isEmpty()) return null;
        if (allFastNfkc) {
            return canonicalizeFastNfkc(providerLine, segments, hasWordContinuation);
        }
        CanonicalLine canonical = SyllableCanonicalizer.canonicalize(
                "line-" + lineStartMs + "-" + lineEndMs, providerLine, segments);
        return new ParsedSyllableLine(SyllableCanonicalizer.displayText(canonical, segments), segments);
    }

    /**
     * Exact NFKC-identity fast path matching {@link SyllableCanonicalizer#canonicalize} +
     * {@link SyllableCanonicalizer#displayText} without intermediate {@code SourceSpan},
     * {@code HashMap}, {@code Normalizer.NFKC}, or O(N^2) {@code StringBuilder.toString()} work.
     */
    private static ParsedSyllableLine canonicalizeFastNfkc(String providerLine,
                                                           ArrayList<SyllableSegment> segments,
                                                           boolean hasWordContinuation) {
        int segCount = segments.size();
        String cand = providerLine == null ? "" : trimAsciiSpace(providerLine);
        boolean completeAligned = false;
        boolean completeHasWs = false;
        boolean[] sepHasSpace = null;
        if (!cand.isEmpty()) {
            int candLen = cand.length();
            int cursor = 0;
            boolean ok = true;
            if (segCount > 1) sepHasSpace = new boolean[segCount - 1];
            for (int i = 0; i < segCount; i++) {
                String core = segments.get(i).text;
                if (core.isEmpty()) { ok = false; break; }
                int found = cand.indexOf(core, cursor);
                if (found < 0 || !onlyAsciiSpace(cand, cursor, found)) { ok = false; break; }
                if (i > 0) sepHasSpace[i - 1] = found > cursor;
                cursor = found + core.length();
            }
            if (ok && onlyAsciiSpace(cand, cursor, candLen)) {
                completeAligned = true;
                completeHasWs = cand.indexOf(' ') >= 0;
            }
        }
        int totalCap = segCount;
        for (int i = 0; i < segCount; i++) totalCap += segments.get(i).text.length();
        StringBuilder out = new StringBuilder(totalCap);
        for (int i = 0; i < segCount; i++) {
            SyllableSegment cur = segments.get(i);
            String curCore = cur.text;
            int startCp = out.length();
            out.append(curCore);
            int endCp = out.length();
            cur.canonicalStartCp = startCp;
            cur.canonicalEndCp = endCp;
            if (i == segCount - 1) {
                cur.boundaryAfter = false;
                cur.boundaryProvenance = "lineEnd";
                cur.partOfWord = true;
                continue;
            }
            SyllableSegment next = segments.get(i + 1);
            boolean sepWs = completeAligned && sepHasSpace[i];
            String curRaw = cur.sourceText;
            String nextRaw = next.sourceText;
            String nextCore = next.text;
            boolean numericPerson = ("1".equals(curCore) || "2".equals(curCore))
                    && !nextCore.isEmpty() && nextCore.charAt(0) == '人';
            boolean rawEdgeWs = endsWithSpace(curRaw) || startsWithSpace(nextRaw);
            boolean providerGap = rawEdgeWs || sepWs;
            boolean boundary;
            String provenance;
            if (numericPerson && providerGap) {
                boundary = false;
                provenance = "numericPerson";
            } else if (rawEdgeWs) {
                boundary = true;
                provenance = "rawEdgeWhitespace";
            } else if (sepWs) {
                boundary = true;
                provenance = "completeProviderLine";
            } else if (hasWordContinuation && Boolean.FALSE.equals(cur.providerPartOfWord)
                    && !curCore.isEmpty() && !nextCore.isEmpty()
                    && isFastJapaneseChar(curCore.charAt(curCore.length() - 1))
                    && isFastJapaneseChar(nextCore.charAt(0))) {
                boundary = true;
                provenance = "providerWordBoundary";
            } else {
                int scriptRel = fastScriptRelation(curCore, nextCore);
                if (scriptRel == 1) {
                    boundary = false;
                    provenance = "scriptFallback";
                } else if (scriptRel == 2) {
                    boundary = true;
                    provenance = "scriptFallback";
                } else if (completeAligned && !sepWs && completeHasWs) {
                    boundary = false;
                    provenance = "completeProviderLineCompact";
                } else if (cur.providerPartOfWord != null) {
                    boundary = !cur.providerPartOfWord;
                    provenance = "providerFlagAfterSpan";
                } else if (completeAligned) {
                    boundary = false;
                    provenance = "completeProviderLineCompact";
                } else {
                    boundary = false;
                    provenance = "unresolved";
                }
            }
            cur.boundaryAfter = boundary;
            cur.boundaryProvenance = provenance;
            cur.partOfWord = !boundary;
            if (boundary) out.append(' ');
        }
        return new ParsedSyllableLine(out.toString(), segments);
    }

    private static boolean isFastNfkcIdentity(String s) {
        if (s == null) return true;
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if ((c >= 0x20 && c <= 0x7E)
                    || (c >= 0x4E00 && c <= 0x9FFF)
                    || (c >= 0x3041 && c <= 0x3096)
                    || (c >= 0x30A1 && c <= 0x30FA)
                    || c == 0x30FC
                    || (c >= 0xAC00 && c <= 0xD7A3)
                    || (c >= 0x0410 && c <= 0x044F)
                    || c == 0x3001 || c == 0x3002
                    || (c >= 0x300C && c <= 0x300F)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static String trimAsciiSpace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == ' ') start++;
        while (end > start && s.charAt(end - 1) == ' ') end--;
        return (start == 0 && end == s.length()) ? s : s.substring(start, end);
    }

    private static boolean onlyAsciiSpace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            if (s.charAt(i) != ' ') return false;
        }
        return true;
    }

    private static boolean startsWithSpace(String s) {
        return !s.isEmpty() && s.charAt(0) == ' ';
    }

    private static boolean endsWithSpace(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == ' ';
    }

    private static int fastScriptRelation(String previous, String next) {
        if (previous.isEmpty() || next.isEmpty()) return 0;
        char prevChar = previous.charAt(previous.length() - 1);
        char nextChar = next.charAt(0);
        if (("1".equals(previous) || "2".equals(previous)) && nextChar == '人') return 1;
        if (isFastClosingPunct(nextChar) || isFastJoinPunct(nextChar)
                || isFastOpeningPunct(prevChar) || isFastJoinPunct(prevChar)) {
            return 1;
        }
        boolean prevJa = isFastJapaneseChar(prevChar);
        boolean nextJa = isFastJapaneseChar(nextChar);
        if (prevJa && nextJa) return 1;
        if ((isFastLatinOrDigit(prevChar) && nextJa) || (prevJa && isFastLatinOrDigit(nextChar))) {
            return 2;
        }
        int prevScript = fastLetterScript(prevChar);
        int nextScript = fastLetterScript(nextChar);
        if (prevScript != 0 && nextScript != 0 && prevScript != nextScript) return 2;
        return 0;
    }

    private static boolean isFastJapaneseChar(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0x3041 && c <= 0x3096)
                || (c >= 0x30A1 && c <= 0x30FA);
    }

    private static boolean isFastLatinOrDigit(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }

    private static int fastLetterScript(char c) {
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) return 1;
        if (c >= 0xAC00 && c <= 0xD7A3) return 2;
        if (c >= 0x4E00 && c <= 0x9FFF) return 3;
        if (c >= 0x3041 && c <= 0x3096) return 4;
        if (c >= 0x30A1 && c <= 0x30FA) return 5;
        if (c >= 0x0410 && c <= 0x044F) return 6;
        return 0;
    }

    private static boolean isFastClosingPunct(char c) {
        return c == ',' || c == '.' || c == ';' || c == ':' || c == '!' || c == '?'
                || c == ')' || c == ']' || c == '}'
                || c == '、' || c == '。' || c == '」' || c == '』';
    }

    private static boolean isFastOpeningPunct(char c) {
        return c == '(' || c == '[' || c == '{' || c == '「' || c == '『';
    }

    private static boolean isFastJoinPunct(char c) {
        return c == '\'' || c == '-';
    }

    /**
     * mode 0 = TransliteratedText / RomanizedText combined;
     * mode 1 = TransliteratedText only;
     * mode 2 = RomanizedText only;
     * mode 3 = TranslatedText family.
     */
    private static String joinRawSecondarySyllables(List<RawSyllable> syllables,
                                                    List<SyllableSegment> segments, int mode) {
        if (syllables == null || segments == null) return "";
        StringBuilder out = null;
        SyllableSegment previousNonBlank = null;
        int rawSize = syllables.size();
        for (int i = 0, n = segments.size(); i < n; i++) {
            SyllableSegment segment = segments.get(i);
            int sourceIndex;
            try {
                sourceIndex = Integer.parseInt(segment.spanId);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (sourceIndex < 0 || sourceIndex >= rawSize) continue;
            RawSyllable syllable = syllables.get(sourceIndex);
            if (syllable == null) continue;
            String raw;
            if (mode == 0) {
                raw = syllable.translit != null ? syllable.translit : syllable.romanized;
            } else if (mode == 1) {
                raw = syllable.translit;
            } else if (mode == 2) {
                raw = syllable.romanized;
            } else {
                raw = syllable.translated;
            }
            if (raw == null || raw.isEmpty()) continue;
            String text = cleanInvisibles(raw);
            if (isBlank(text)) continue;
            if (out == null) out = new StringBuilder();
            if (out.length() > 0 && !Character.isWhitespace(out.codePointBefore(out.length()))) {
                if (previousNonBlank != null && previousNonBlank.boundaryAfter) out.append(' ');
            }
            out.append(text);
            previousNonBlank = segment;
        }
        return out == null ? "" : out.toString().trim();
    }

    private static JapaneseReading readJapaneseReadingRawStream(FastJsonCursor r) {
        r.beginObject();
        String sourceText = "";
        int srcPrio = Integer.MAX_VALUE;
        String romaji = "";
        int romPrio = Integer.MAX_VALUE;
        ArrayList<JapaneseReading.FuriganaSegment> furigana = new ArrayList<>();
        int furiPrio = Integer.MAX_VALUE;
        ArrayList<JapaneseReading.ReadingGroup> groups = new ArrayList<>();
        int grpPrio = Integer.MAX_VALUE;
        for (boolean first = true; r.nextObjectField(first); first = false) {
            int p;
            if ((p = r.keyPrioLow("sourceText")) >= 0) {
                String v = r.readOptString();
                if (v != null && p <= srcPrio) { srcPrio = p; sourceText = v; }
            } else if ((p = r.keyPrioLow("romaji")) >= 0) {
                String v = r.readOptString();
                if (v != null && p <= romPrio) { romPrio = p; romaji = v; }
            } else if ((p = r.keyPrioLow("furigana")) >= 0) {
                if (r.peekChar() == '[') {
                    ArrayList<JapaneseReading.FuriganaSegment> list = new ArrayList<>();
                    r.beginArray();
                    for (boolean af = true; r.nextArrayElement(af); af = false) {
                        if (r.peekChar() != '{') { r.skipValue(); continue; }
                        r.beginObject();
                        int start = 0, end = 0, sp = Integer.MAX_VALUE, ep = Integer.MAX_VALUE, rp = Integer.MAX_VALUE;
                        String kana = "";
                        for (boolean ff = true; r.nextObjectField(ff); ff = false) {
                            int fp;
                            if ((fp = r.keyPrioLow("start")) >= 0) {
                                if (r.readOptDouble() && fp <= sp) { sp = fp; start = (int) r.lastDouble; }
                            } else if ((fp = r.keyPrioLow("end")) >= 0) {
                                if (r.readOptDouble() && fp <= ep) { ep = fp; end = (int) r.lastDouble; }
                            } else if ((fp = r.keyPrioLow("reading")) >= 0) {
                                String s = r.readOptString();
                                if (s != null && fp <= rp) { rp = fp; kana = s; }
                            } else {
                                r.skipValue();
                            }
                        }
                        if (!isBlank(kana) && end > start) {
                            list.add(new JapaneseReading.FuriganaSegment(start, end, kana));
                        }
                    }
                    if (p <= furiPrio) { furiPrio = p; furigana = list; }
                } else {
                    r.skipValue();
                }
            } else if ((p = r.keyPrioLow("groups")) >= 0) {
                if (r.peekChar() == '[') {
                    ArrayList<JapaneseReading.ReadingGroup> list = new ArrayList<>();
                    r.beginArray();
                    for (boolean af = true; r.nextArrayElement(af); af = false) {
                        if (r.peekChar() != '{') { r.skipValue(); continue; }
                        r.beginObject();
                        int start = 0, end = 0, sp = Integer.MAX_VALUE, ep = Integer.MAX_VALUE, rp = Integer.MAX_VALUE;
                        String gr = "";
                        for (boolean ff = true; r.nextObjectField(ff); ff = false) {
                            int fp;
                            if ((fp = r.keyPrioLow("start")) >= 0) {
                                if (r.readOptDouble() && fp <= sp) { sp = fp; start = (int) r.lastDouble; }
                            } else if ((fp = r.keyPrioLow("end")) >= 0) {
                                if (r.readOptDouble() && fp <= ep) { ep = fp; end = (int) r.lastDouble; }
                            } else if ((fp = r.keyPrioLow("romaji")) >= 0) {
                                String s = r.readOptString();
                                if (s != null && fp <= rp) { rp = fp; gr = s; }
                            } else {
                                r.skipValue();
                            }
                        }
                        if (!isBlank(gr) && end > start) {
                            list.add(new JapaneseReading.ReadingGroup(start, end, gr));
                        }
                    }
                    if (p <= grpPrio) { grpPrio = p; groups = list; }
                } else {
                    r.skipValue();
                }
            } else {
                r.skipValue();
            }
        }
        return new JapaneseReading(sourceText, romaji, furigana, groups);
    }

    private static JapaneseReading resolveRawJapaneseReading(JapaneseReading raw, String fallbackSourceText) {
        if (raw == null) return null;
        String sourceText = isBlank(raw.sourceText) ? fallbackSourceText : raw.sourceText;
        if (isBlank(sourceText) && isBlank(raw.romaji) && raw.furigana.isEmpty()) return null;
        return SpicyJapaneseChineseProcessor.finalizeParsedJapaneseReading(
                new JapaneseReading(sourceText, raw.romaji, raw.furigana, raw.groups));
    }

    private static void maybeCaptureFallbackSourceOrSkip(FastJsonCursor r, String[] fallbackSource) {
        if (r.keyIsSourceAlias()) {
            String v = r.readOptString();
            if (v != null && !isBlank(v) && isBlank(fallbackSource[0])) {
                fallbackSource[0] = v;
            }
            return;
        }
        r.skipValue();
    }

    public interface Finalizer {
        void finalizeParsedDocument(Context context, LyricsDocument doc);
    }

    @Override
    public LyricsDocument parseNeteaseLyrics(Context context, SpotifyTrack track, String body) {
        return EastAsianLyricsParser.parseNeteaseLyrics(this, context, track, body);
    }

    @Override
    public LyricsDocument parseNeteaseWordLyrics(Context context, SpotifyTrack track, String body) {
        return EastAsianLyricsParser.parseNeteaseWordLyrics(this, context, track, body);
    }

    @Override
    public LyricsDocument parseQqMusicLyrics(Context context, SpotifyTrack track, String body) {
        return EastAsianLyricsParser.parseQqMusicLyrics(this, context, track, body);
    }

    @Override
    public LyricsDocument parseQqWordLyrics(Context context, SpotifyTrack track, String rawResponse) {
        return EastAsianLyricsParser.parseQqWordLyrics(this, context, track, rawResponse);
    }
}
