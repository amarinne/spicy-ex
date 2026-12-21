package com.eza.spicyex.lyrics.cache;

import com.eza.spicyex.lyrics.catalog.ArtifactKind;
import com.eza.spicyex.lyrics.catalog.CatalogStore;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.testsupport.FakeAndroidContext;

import org.junit.Test;

import com.eza.spicyex.lyrics.session.LayerConfigIds;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LyricCachesTest {
    @Test
    public void localWholeLineAuthorityBumpsTheReadingCacheIdentity() {
        assertEquals(12, ProcessedLyricsCache.READING_SCHEMA_VERSION);
        String options = RomanizationOptions.DEFAULTS.cacheKey();
        String old = LayerConfigIds.sound(true, options, "ru", 3);
        String current = LayerConfigIds.sound(true, options, "ru",
                ProcessedLyricsCache.READING_SCHEMA_VERSION);

        assertFalse("v3 line-fallback plans must not survive as current local coverage",
                old.equals(current));
    }

    @Test
    public void catalogArtifactsAreFiledUnderTheLyricBodyTheirKeyNames() {
        assertEquals("abc", LyricCaches.digestOf(LyricCaches.soundArtifactKey("abc", "cfg|x")));
        assertEquals("abc", LyricCaches.digestOf(LyricCaches.meaningArtifactKey("abc", "en")));
        assertEquals("abc", LyricCaches.digestOf(LyricCaches.detectionArtifactKey("abc", 4)));
        assertEquals("", LyricCaches.digestOf(LyricCaches.providerDetectionKey("hello")));
        assertEquals("", LyricCaches.digestOf(null));
    }

    @Test
    public void cacheKeysNormalizeUnknownLanguageToAuto() {
        assertEquals("auto", LyricCaches.sourceLanguageForCache(null));
        assertEquals("auto", LyricCaches.sourceLanguageForCache("unknown"));
        assertEquals("ja", LyricCaches.sourceLanguageForCache("ja"));
        assertEquals("hi", LyricCaches.sourceLanguageForCache("hin"));
    }

    @Test
    public void soundAndMeaningArtifactKeysShareNothingButTheCanonicalDigest() {
        String sound = LyricCaches.soundArtifactKey("digest-a",
                LayerConfigIds.sound(true, RomanizationOptions.DEFAULTS.cacheKey(), "ja", 3));
        String meaning = LyricCaches.meaningArtifactKey("digest-a",
                LayerConfigIds.meaning(true, "google_unofficial", "en", "auto", "auto", "google_draft"));

        assertTrue(sound.contains("digest-a"));
        assertTrue(meaning.contains("digest-a"));
        assertTrue(!sound.equals(meaning));
        // No Meaning input may appear in the Sound key.
        assertTrue(!sound.contains("google_unofficial"));
        assertTrue(!sound.contains("target="));
        // No Sound input may appear in the Meaning key.
        assertTrue(!meaning.contains("cn="));
        assertTrue(!meaning.contains("kr="));
    }

    @Test
    public void readingStyleArtifactKeysSeparateByModeAndDigest() {
        String rr = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.RR_STANDARD.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);
        String vn = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.VN_PRONUNCIATION.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);

        assertFalse(LyricCaches.soundArtifactKey("digest-a", rr)
                .equals(LyricCaches.soundArtifactKey("digest-a", vn)));
        assertFalse(LyricCaches.soundArtifactKey("digest-a", rr)
                .equals(LyricCaches.soundArtifactKey("digest-b", rr)));
    }

    @Test
    public void aStoredReadingRecordIsRejectedWhenItsModeIsNoLongerCurrent() {
        String rr = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.RR_STANDARD.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);
        String vn = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.VN_PRONUNCIATION.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);
        com.google.gson.JsonObject stored =
                ProcessedLyricsCache.newRecordHeader("SOUND", "digest-a", rr, true);

        assertTrue(ProcessedLyricsCache.recordMatches(stored, "digest-a", rr));
        // Reading isolation lives in the record now that the key is digest-only.
        assertFalse(ProcessedLyricsCache.recordMatches(stored, "digest-a", vn));
        assertFalse(ProcessedLyricsCache.recordMatches(stored, "digest-b", rr));
        assertFalse(ProcessedLyricsCache.recordMatches(null, "digest-a", rr));
    }

    @Test
    public void meaningKeyTracksBackendTargetAndSourceModeOnly() {
        String autoGoogle = LayerConfigIds.meaning(true, "google_unofficial", "en", "auto", "auto", "google_draft");
        String spanishGoogle = LayerConfigIds.meaning(true, "google_unofficial", "es", "auto", "auto", "google_draft");
        String manualGoogle = LayerConfigIds.meaning(true, "google_unofficial", "en", "manual", "hi", "google_draft");
        String disabled = LayerConfigIds.meaning(false, "disabled", "en", "auto", "auto", "google_draft");

        assertTrue(!autoGoogle.equals(spanishGoogle));
        assertTrue(!autoGoogle.equals(manualGoogle));
        assertTrue(!autoGoogle.equals(disabled));
    }

    @Test
    public void soundConfigTracksKoreanDisplayModeAndNothingFromMeaning() {
        String rr = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.RR_STANDARD.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);
        String vn = LayerConfigIds.sound(true,
                new RomanizationOptions("pinyin", KoreanDisplayMode.VN_PRONUNCIATION.value, false, "Russian", false)
                        .cacheKey(), "ko", 3);

        assertTrue(!rr.equals(vn));
        assertTrue(!rr.contains("target="));
    }

    @Test
    public void storageUsageIncludesCatalogBackedSoundMeaningAndDetectionArtifacts() {
        FakeAndroidContext context = new FakeAndroidContext();
        Map<String, ArtifactKind> kinds = new HashMap<>();
        Map<String, String> payloads = new HashMap<>();
        CatalogStore.setArtifactStoreForTest(new CatalogStore.ArtifactStore() {
            @Override public String get(String key) { return payloads.get(key); }
            @Override public boolean put(String key, ArtifactKind kind, String digest, String payload) {
                kinds.put(key, kind);
                payloads.put(key, payload);
                return true;
            }
            @Override public boolean delete(ArtifactKind kind) {
                kinds.entrySet().removeIf(e -> {
                    if (e.getValue() == kind) {
                        payloads.remove(e.getKey());
                        return true;
                    }
                    return false;
                });
                return true;
            }
            @Override public int count(ArtifactKind kind) {
                int c = 0;
                for (ArtifactKind k : kinds.values()) if (k == kind) c++;
                return c;
            }
            @Override public long bytes(ArtifactKind kind) {
                long total = 0L;
                for (Map.Entry<String, ArtifactKind> entry : kinds.entrySet()) {
                    if (entry.getValue() == kind) {
                        total += payloads.get(entry.getKey()).getBytes(StandardCharsets.UTF_8).length;
                    }
                }
                return total;
            }
        });
        try {
            String soundPayload = "{\"sound\":\"あいう\"}";
            String meaningPayload = "{\"meaning\":\"hello world\"}";
            String detectPayload = "{\"detect\":\"ja\"}";
            String detectTextPayload = "{\"detectText\":\"ko\"}";

            assertTrue(LyricCaches.putSoundArtifact(context,
                    LyricCaches.soundArtifactKey("d1", "cfg"), soundPayload));
            assertTrue(LyricCaches.putMeaningArtifact(context,
                    LyricCaches.meaningArtifactKey("d1", "en"), meaningPayload));
            assertTrue(LyricCaches.putDetectionArtifact(context,
                    LyricCaches.detectionArtifactKey("d1", 1), detectPayload));
            assertTrue(LyricCaches.putDetectionArtifact(context,
                    LyricCaches.providerDetectionKey("hello"), detectTextPayload));

            long soundBytes = soundPayload.getBytes(StandardCharsets.UTF_8).length;
            long meaningBytes = meaningPayload.getBytes(StandardCharsets.UTF_8).length;
            long detectBytes = detectPayload.getBytes(StandardCharsets.UTF_8).length
                    + detectTextPayload.getBytes(StandardCharsets.UTF_8).length;

            assertEquals(soundBytes, LyricCaches.soundStoreUsageBytes(context));
            assertEquals(meaningBytes, LyricCaches.meaningStoreUsageBytes(context));
            assertEquals(detectBytes, LyricCaches.detectionStoreUsageBytes(context));
            assertEquals(soundBytes + meaningBytes + detectBytes,
                    CacheStoragePolicy.localStoredTotal(context));
        } finally {
            CatalogStore.setArtifactStoreForTest(null);
        }
    }

}
