package com.eza.spicyex.lyrics.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.Arrays;
import java.util.HashSet;

import org.junit.Test;

public class GoogleEnhancerTest {
    @Test
    public void parsesMarkedBatchTranslation() {
        String body = "[[[\"[[SPX_000]] First translated\\n[[SPX_001]] Second translated\",null,null,null]]]";

        Map<Integer, String> parsed = GoogleEnhancer.parseBatchTranslation(body);

        assertEquals("First translated", parsed.get(0));
        assertEquals("Second translated", parsed.get(1));
    }

    @Test public void translatedMarkerShapesKeepTheirOwnRow() {
        for (String marker : Arrays.asList("[[SPX\u00a0_\u30001]]", "[SPX-1]", "【S PX_1】")) {
            String body = new com.google.gson.Gson().toJson(new String[][][]{
                    {{"[[SPX_000]] First translated " + marker + " Second translated"}}});
            Map<Integer, String> parsed = GoogleEnhancer.parseBatchTranslation(body);
            assertEquals(marker, "First translated", parsed.get(0));
            assertEquals(marker, "Second translated", parsed.get(1));
        }
    }

    @Test public void translationWithUnrecoverableMarkerIsNotDisplayable() {
        for (String marker : Arrays.asList("[[SPX_008]]", "[SPX-8]", "【SPX_八】", "SPX_008]]")) {
            assertFalse(marker, GoogleEnhancer.shouldDisplayTranslation("Hello", marker + " Bonjour"));
        }
        assertTrue(GoogleEnhancer.shouldDisplayTranslation("Hello", "SPX 500 options"));
        assertTrue(GoogleEnhancer.shouldDisplayTranslation("Hello", "[Chorus] Bonjour"));
    }

    @Test public void pollutedCachedReadingsAreRequestedAgain() {
        java.util.List<GoogleEnhancer.BatchLine> lines = Arrays.asList(new GoogleEnhancer.BatchLine(7, "Привет"));
        Map<Integer, String> cached = new java.util.LinkedHashMap<>();
        assertEquals(lines, GoogleEnhancer.romanizePending("track", "ru", lines,
                key -> "[SPX-8] Privet", cached));
        assertTrue(cached.isEmpty());
        Map<Integer, String> writes = new java.util.LinkedHashMap<>();
        Map<String, String> cacheWrites = new java.util.LinkedHashMap<>();
        assertEquals(lines, GoogleEnhancer.applyRomanized(lines,
                java.util.Collections.singletonMap(0, "[SPX-8] Privet"), "track", "ru", writes, cacheWrites));
        assertTrue(writes.isEmpty());
        assertTrue(cacheWrites.isEmpty());
    }

    @Test
    public void batchResultStartsAsPrivacySafeEmptyEvidence() {
        GoogleEnhancer.BatchResult result = new GoogleEnhancer.BatchResult();

        assertEquals(0, result.requestedCount);
        assertEquals(0, result.networkAttempts);
        assertEquals(0, result.httpStatus);
        assertEquals("", result.failureReason);
    }

    @Test
    public void rescueListContainsOnlyStillMissingRows() {
        assertEquals(Arrays.asList(1, 3), LyricsMeaningLane.untranslated(
                Arrays.asList(0, 1, 2, 3), new HashSet<>(Arrays.asList(0, 2))));
    }

    @Test
    public void sameTextIgnoresWhitespaceOnlyDifferences() {
        assertTrue(GoogleEnhancer.sameText(" hello   world ", "hello world"));
    }

    @Test
    public void sameTextIgnoresFormattingOnlyDifferences() {
        assertTrue(GoogleEnhancer.sameText("Teach me how to say good night…", "teach me how to say good night"));
        assertTrue(GoogleEnhancer.sameText("Hello — world!", "hello world"));
        assertTrue(GoogleEnhancer.sameText("it’s ok", "it's ok"));
    }

    @Test
    public void hidesRomanizationEchoesFromTranslation() {
        assertFalse(GoogleEnhancer.shouldDisplayTranslation("Алдадыңбы,", "Aldadynby,"));
        assertFalse(GoogleEnhancer.shouldDisplayTranslation("Чалбадыңбы,", "Chalbadynby,"));
        assertFalse(GoogleEnhancer.shouldDisplayTranslation("中国", "zhong guo"));
    }

    @Test
    public void showsRealTranslations() {
        assertTrue(GoogleEnhancer.shouldDisplayTranslation("Алдадыңбы,", "did you cheat"));
        assertTrue(GoogleEnhancer.shouldDisplayTranslation("Больше не радуешь лучами,", "You no longer please with rays,"));
        assertTrue(GoogleEnhancer.shouldDisplayTranslation("中国", "China"));
    }

    @Test
    public void laneIdentitySplitsTheRequestThrottle() {
        assertEquals("SOUND", GoogleEnhancer.laneOf(tagged("SOUND#12")));
        assertEquals("MEANING", GoogleEnhancer.laneOf(tagged("MEANING#13")));
        // Two runs of the same lane share a throttle; the two lanes do not.
        assertEquals(GoogleEnhancer.laneOf(tagged("SOUND#1")), GoogleEnhancer.laneOf(tagged("SOUND#99")));
        assertNotEquals(GoogleEnhancer.laneOf(tagged("SOUND#1")), GoogleEnhancer.laneOf(tagged("MEANING#1")));
        assertEquals("default", GoogleEnhancer.laneOf(tagged("")));
        assertEquals("default", GoogleEnhancer.laneOf(null));
    }

    @Test
    public void cachedGoogleEnhancementsHitAutoSourceKeyAndSanitizeResults() {
        com.eza.spicyex.lyrics.LyricsDocument doc = new com.eza.spicyex.lyrics.LyricsDocument();
        doc.trackId = "track-ja-1";
        doc.language = "ja";
        com.eza.spicyex.lyrics.LyricsLine goodLine = new com.eza.spicyex.lyrics.LyricsLine();
        goodLine.text = "こんにちは";
        com.eza.spicyex.lyrics.LyricsLine markerLine = new com.eza.spicyex.lyrics.LyricsLine();
        markerLine.text = "さようなら";
        doc.lines.add(goodLine);
        doc.lines.add(markerLine);

        com.eza.spicyex.lyrics.ai.TranslationConfig translation =
                com.eza.spicyex.lyrics.ai.TranslationConfig.read(null);
        String sourceLang = doc.language;
        SpicyProcessing.ProcessingFlags flags = SpicyProcessing.flagsFor(
                LyricsDocumentProcessor.collectText(doc), sourceLang, translation.target);

        Map<String, String> cache = new java.util.HashMap<>();
        cache.put(com.eza.spicyex.lyrics.cache.LyricCaches.translationKey(
                doc.trackId, "auto", translation.target, goodLine.text), "Hello");
        cache.put(com.eza.spicyex.lyrics.cache.LyricCaches.translationKey(
                doc.trackId, "auto", translation.target, markerLine.text), "[[SPX_001]] Goodbye");

        LyricsDocumentProcessor.applyCachedGoogleEnhancements(doc, translation, sourceLang, flags, cache::get);

        assertEquals("Hello", goodLine.translatedText);
        assertTrue("marker residue must be rejected", markerLine.translatedText == null || markerLine.translatedText.isEmpty());
    }

    private static okhttp3.Request tagged(String tag) {
        okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url("https://example.invalid/").get();
        if (tag != null) builder.tag(String.class, tag);
        return builder.build();
    }
}
