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
            seg.spanId = String.valueOf(i);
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
        if (syllable.has("IsPartOfWord")) return syllable.get("IsPartOfWord").getAsBoolean();
        if (syllable.has("isPartOfWord")) return syllable.get("isPartOfWord").getAsBoolean();
        return null;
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
