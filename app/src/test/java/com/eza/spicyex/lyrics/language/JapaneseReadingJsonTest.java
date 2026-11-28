package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class JapaneseReadingJsonTest {

    @Test
    public void roundTripsJapaneseReadingThroughCanonicalCodec() {
        JapaneseReading original =
                new JapaneseReading(
                        "夢を見る",
                        "yume wo miru",
                        Collections.singletonList(
                                new JapaneseReading.FuriganaSegment(0, 1, "ゆめ")),
                        Arrays.asList(
                                new JapaneseReading.ReadingGroup(0, 1, "yume"),
                                new JapaneseReading.ReadingGroup(1, 2, "wo"),
                                new JapaneseReading.ReadingGroup(2, 4, "miru")
                        )
                );

        JsonObject envelope = new JsonObject();
        envelope.add("japaneseReading", JapaneseReadingJson.toJson(original));

        JapaneseReading decoded = JapaneseReadingJson.fromJson(envelope);
        assertNotNull(decoded);
        assertEquals("夢を見る", decoded.sourceText);
        assertEquals("yume wo miru", decoded.romaji);
        assertEquals(1, decoded.furigana.size());
        assertEquals("ゆめ", decoded.furigana.get(0).reading);
        assertEquals(3, decoded.groups.size());
    }

    @Test
    public void returnsNullWhenEnvelopeHasNoReading() {
        assertNull(JapaneseReadingJson.fromJson(new JsonObject()));
    }
}
