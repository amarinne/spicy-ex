package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.eza.spicyex.lyrics.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;

import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;

/** Canonical JSON codec for {@link JapaneseReading}. */
public final class JapaneseReadingJson {
    private JapaneseReadingJson() {
    }

    public static JapaneseReading fromJson(JsonObject object) {
        return fromJson(object, "");
    }

    public static JapaneseReading fromJson(
            JsonObject object, String fallbackSourceText) {
        JsonObject reading = Json.optObject(object, "JapaneseReading", "japaneseReading");
        if (reading == null) return null;
        String sourceText = Json.optString(reading, "sourceText", "SourceText");
        if (isBlank(sourceText)) sourceText = fallbackSourceText;
        String romaji = Json.optString(reading, "romaji", "Romaji");
        JsonArray furiganaArray = Json.optArray(reading, "furigana", "Furigana");
        ArrayList<JapaneseReading.FuriganaSegment> furigana = new ArrayList<>();
        if (furiganaArray != null) {
            for (JsonElement segmentElement : furiganaArray) {
                if (!segmentElement.isJsonObject()) continue;
                JsonObject segment = segmentElement.getAsJsonObject();
                int start = (int) Json.optDouble(segment, 0d, "start", "Start");
                int end = (int) Json.optDouble(segment, 0d, "end", "End");
                String kana = Json.optString(segment, "reading", "Reading");
                if (isBlank(kana) || end <= start) continue;
                furigana.add(new JapaneseReading.FuriganaSegment(start, end, kana));
            }
        }
        JsonArray groupsArray = Json.optArray(reading, "groups", "Groups");
        ArrayList<JapaneseReading.ReadingGroup> groups = new ArrayList<>();
        if (groupsArray != null) {
            for (JsonElement groupElement : groupsArray) {
                if (!groupElement.isJsonObject()) continue;
                JsonObject group = groupElement.getAsJsonObject();
                int start = (int) Json.optDouble(group, 0d, "start", "Start");
                int end = (int) Json.optDouble(group, 0d, "end", "End");
                String groupRomaji = Json.optString(group, "romaji", "Romaji");
                if (isBlank(groupRomaji) || end <= start) continue;
                groups.add(new JapaneseReading.ReadingGroup(start, end, groupRomaji));
            }
        }
        if (isBlank(sourceText) && isBlank(romaji) && furigana.isEmpty()) return null;
        return SpicyJapaneseChineseProcessor.finalizeParsedJapaneseReading(
                new JapaneseReading(sourceText, romaji, furigana, groups));
    }

    public static JsonObject toJson(JapaneseReading reading) {
        JsonObject object = new JsonObject();
        object.addProperty("sourceText", safe(reading.sourceText));
        object.addProperty("romaji", safe(reading.romaji));
        JsonArray furigana = new JsonArray();
        if (reading.furigana != null) {
            for (JapaneseReading.FuriganaSegment segment : reading.furigana) {
                if (segment == null || isBlank(segment.reading)) continue;
                JsonObject item = new JsonObject();
                item.addProperty("start", segment.start);
                item.addProperty("end", segment.end);
                item.addProperty("reading", segment.reading);
                furigana.add(item);
            }
        }
        object.add("furigana", furigana);
        JsonArray groups = new JsonArray();
        if (reading.groups != null) {
            for (JapaneseReading.ReadingGroup group : reading.groups) {
                if (group == null || isBlank(group.romaji) || group.end <= group.start) continue;
                JsonObject item = new JsonObject();
                item.addProperty("start", group.start);
                item.addProperty("end", group.end);
                item.addProperty("romaji", group.romaji);
                groups.add(item);
            }
        }
        object.add("groups", groups);
        return object;
    }
}
