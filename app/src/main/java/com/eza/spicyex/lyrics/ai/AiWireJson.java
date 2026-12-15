package com.eza.spicyex.lyrics.ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Reads provider JSON without coercing arrays or objects into scalar fields. */
final class AiWireJson {
    private AiWireJson() {}

    static JsonObject objectOf(String body) {
        try {
            JsonElement parsed = JsonParser.parseString(AiText.nz(body));
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (RuntimeException notJson) {
            return null;
        }
    }

    static String stringOf(JsonObject source, String key) {
        JsonElement value = source == null ? null : source.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    static int intOf(JsonObject source, String key) {
        JsonElement value = source == null ? null : source.get(key);
        try {
            return value != null && value.isJsonPrimitive() ? value.getAsInt() : 0;
        } catch (RuntimeException notANumber) {
            return 0;
        }
    }
}
