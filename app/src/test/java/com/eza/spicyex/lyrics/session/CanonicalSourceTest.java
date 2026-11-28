package com.eza.spicyex.lyrics.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.CatalogSource;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SpicyOrgPolicy;
import com.eza.spicyex.lyrics.SyllableSegment;

/** Canonical base codec, source shape, and replacement identity. */
public class CanonicalSourceTest {

    // --- source shape -------------------------------------------------------

    @Test
    public void syncedDetectionCoversTheTimingTypesTheParsersEmit() {
        assertTrue(LyricsSourcePolicy.isSynced("Line"));
        assertTrue(LyricsSourcePolicy.isSynced("Syllable"));
        assertTrue(LyricsSourcePolicy.isSynced("word"));
        assertFalse(LyricsSourcePolicy.isSynced("Static"));
        assertFalse(LyricsSourcePolicy.isSynced("Unknown"));
        assertFalse(LyricsSourcePolicy.isSynced(null));
    }

    @Test
    public void manualSourceLanguageIsStrictAndNeverFallsBack() {
        assertEquals("hin", LyricsSourcePolicy.effectiveSourceLanguage("manual", "hin", "ja"));
        assertEquals("", LyricsSourcePolicy.effectiveSourceLanguage("manual", "", "ja"));
        assertEquals("ja", LyricsSourcePolicy.effectiveSourceLanguage("auto", "hin", "ja"));
        assertTrue(LyricsSourcePolicy.isStrictSourceLanguage("manual"));
        assertFalse(LyricsSourcePolicy.isStrictSourceLanguage("auto"));
    }

    // --- adoption / replacement identity ------------------------------------

    @Test
    public void theSameSourceArrivingTwiceIsNotAReplacement() {
        assertEquals(CanonicalBaseAdoption.Outcome.UNCHANGED,
                CanonicalBaseAdoption.evaluate(true, "digest-a", "digest-a"));
        assertEquals(4, CanonicalBaseAdoption.nextSourceRevision(4,
                CanonicalBaseAdoption.Outcome.UNCHANGED));
    }

    @Test
    public void aDifferentSourceReplacesTheBaseAndBumpsTheRevision() {
        assertEquals(CanonicalBaseAdoption.Outcome.REPLACE,
                CanonicalBaseAdoption.evaluate(true, "digest-a", "digest-b"));
        assertEquals(5, CanonicalBaseAdoption.nextSourceRevision(4,
                CanonicalBaseAdoption.Outcome.REPLACE));
    }

    @Test
    public void theFirstSourceAdoptsAtRevisionOne() {
        assertEquals(CanonicalBaseAdoption.Outcome.ADOPT,
                CanonicalBaseAdoption.evaluate(false, "", "digest-a"));
        assertEquals(1, CanonicalBaseAdoption.nextSourceRevision(0,
                CanonicalBaseAdoption.Outcome.ADOPT));
    }

    @Test
    public void anEmptyIncomingDigestNeverDisturbsTheBase() {
        assertEquals(CanonicalBaseAdoption.Outcome.UNCHANGED,
                CanonicalBaseAdoption.evaluate(true, "digest-a", ""));
        assertEquals(CanonicalBaseAdoption.Outcome.UNCHANGED,
                CanonicalBaseAdoption.evaluate(false, "", null));
    }

    @Test
    public void sourceReplacementInvalidatesOnlyArtifactsTiedToTheOldDigest() {
        LyricsDocument first = document("ichi", "ni");
        LyricSession session = LyricSession.of(CanonicalBase.fromDocument("spotify:track:a", first), 1);
        String soundConfig = LayerConfigIds.sound(true, "cn=pinyin", "ja", 3);
        SoundArtifact artifact = new SoundArtifact(session.base.digest, soundConfig,
                new LayerProvenance(LayerAuthority.DETERMINISTIC, "local", "c1", 0L),
                java.util.Collections.singletonList(
                        SoundEntry.line(session.base.rows.get(0).rowId, "ichi-r", "romaji")), false);
        session = session.withSound(session.sound.withArtifact(LayerStatus.READY, artifact, "run-1"));

        LyricSession afterSameSource = session.withReplacedBase(
                CanonicalBase.fromDocument("spotify:track:a", document("ichi", "ni")));
        assertTrue(afterSameSource.sound.hasArtifact());
        assertEquals(1, afterSameSource.identity.sourceRevision);

        LyricSession afterUpgrade = session.withReplacedBase(
                CanonicalBase.fromDocument("spotify:track:a", document("ichi", "ni", "san")));
        assertFalse(afterUpgrade.sound.hasArtifact());
        assertEquals(2, afterUpgrade.identity.sourceRevision);
    }

    // --- durable canonical record -------------------------------------------

    @Test
    public void canonicalRecordRoundTripsSourceTextTimingAndSpans() {
        LyricsDocument original = document("ichi", "ni");
        original.provider = "Spicy Lyrics";
        original.fetchSource = "spotify_native_model:lyrics_view";
        original.type = "Syllable";
        original.songWriters = "someone";
        original.durationMs = 200_000L;
        LyricsLine first = original.lines.get(0);
        first.oppositeAligned = true;
        first.syllables.add(syllable("span-a", "i", 0L, 200L, true));
        first.syllables.add(syllable("span-b", "chi", 200L, 500L, false));
        BackgroundLine background = new BackgroundLine();
        background.text = "hey";
        background.startMs = 100L;
        background.endMs = 300L;
        background.syllables.add(syllable("span-bg", "hey", 100L, 300L, false));
        first.backgroundLines.add(background);

        CanonicalSourceCodec.Record restored = CanonicalSourceCodec.decode(
                CanonicalSourceCodec.encode(original, 3, "digest-a", 1234L));

        assertEquals(3, restored.sourceRevision);
        assertEquals("digest-a", restored.canonicalDigest);
        assertEquals("Spicy Lyrics", restored.document.provider);
        assertEquals("spotify_native_model:lyrics_view", restored.document.fetchSource);
        assertEquals("Syllable", restored.document.type);
        assertEquals("someone", restored.document.songWriters);
        assertEquals(200_000L, restored.document.durationMs);
        assertEquals(2, restored.document.lines.size());
        LyricsLine restoredFirst = restored.document.lines.get(0);
        assertEquals("ichi", restoredFirst.text);
        assertTrue(restoredFirst.oppositeAligned);
        assertEquals(2, restoredFirst.syllables.size());
        assertEquals("span-b", restoredFirst.syllables.get(1).spanId);
        assertEquals(200L, restoredFirst.syllables.get(1).startMs);
        assertEquals(Boolean.TRUE, restoredFirst.syllables.get(0).providerPartOfWord);
        assertNull(restoredFirst.syllables.get(1).providerPartOfWord);
        assertEquals(1, restoredFirst.backgroundLines.size());
        assertEquals("hey", restoredFirst.backgroundLines.get(0).text);
    }

    @Test
    public void canonicalRecordNeverPersistsGeneratedText() {
        LyricsDocument original = document("ichi", "ni");
        original.lines.get(0).romanizedText = "ICHI";
        original.lines.get(0).translatedText = "one";
        original.lines.get(0).chineseMode = "pinyin";
        original.lines.get(0).syllables.add(syllable("span-a", "ichi", 0L, 500L, false));
        original.lines.get(0).syllables.get(0).romanizedText = "ICHI";
        original.includesRomanization = true;
        original.includesTranslation = true;

        String encoded = CanonicalSourceCodec.encode(original, 1, "digest-a", 0L);
        CanonicalSourceCodec.Record restored = CanonicalSourceCodec.decode(encoded);

        assertFalse(encoded.contains("ICHI"));
        assertFalse(encoded.contains("\"one\""));
        assertEquals("", restored.document.lines.get(0).romanizedText);
        assertEquals("", restored.document.lines.get(0).translatedText);
        assertEquals("", restored.document.lines.get(0).chineseMode);
        assertEquals("", restored.document.lines.get(0).syllables.get(0).romanizedText);
        assertFalse(restored.document.includesRomanization);
        assertFalse(restored.document.includesTranslation);
    }

    @Test
    public void cachedCanonicalLineRestoresAuthoredFullwidthPunctuation() {
        LyricsDocument original = document("君は誰?");
        SyllableSegment segment = syllable("0", "誰?", 0L, 500L, false);
        segment.sourceText = "誰？";
        segment.canonicalStartCp = 2;
        segment.canonicalEndCp = 4;
        original.lines.get(0).syllables.add(segment);

        CanonicalSourceCodec.Record restored = CanonicalSourceCodec.decode(
                CanonicalSourceCodec.encode(original, 1, "digest", 0L));

        assertEquals("君は誰？", restored.document.lines.get(0).text);
        assertEquals("誰？", restored.document.lines.get(0).syllables.get(0).text);
    }

    @Test
    public void providerSuppliedTranslationsStayCanonicalSourceData() {
        LyricsDocument original = document("ichi");
        original.lines.get(0).providerTranslatedText = "one";
        original.lines.get(0).providerTranslationLanguage = "en";

        CanonicalSourceCodec.Record restored = CanonicalSourceCodec.decode(
                CanonicalSourceCodec.encode(original, 1, "digest-a", 0L));

        assertEquals("one", restored.document.lines.get(0).providerTranslatedText);
        assertEquals("en", restored.document.lines.get(0).providerTranslationLanguage);
        // Still not displayed text — turning it into translatedText stays the Meaning layer's job.
        assertEquals("", restored.document.lines.get(0).translatedText);
    }

    @Test
    public void restoredCanonicalRecordReproducesTheSameDigest() {
        LyricsDocument original = document("ichi", "ni");
        original.lines.get(0).syllables.add(syllable("span-a", "ichi", 0L, 500L, false));
        CanonicalBase before = CanonicalBase.fromDocument("spotify:track:a", original);

        CanonicalSourceCodec.Record restored = CanonicalSourceCodec.decode(
                CanonicalSourceCodec.encode(original, 1, before.digest, 0L));

        assertEquals(before.digest,
                CanonicalBase.fromDocument("spotify:track:a", restored.document).digest);
    }

    @Test
    public void canonicalBasePinsUpstreamSourceAndDigestAcrossSources() {
        assertPinnedSource("spicy_org", "SpicyLyrics", "apple_music", "apple_music",
                "b310863f759344cb453d80db8f4aa13a5fa14de5e254c0bc452e6e1a12131e81");
        assertPinnedSource("spicy_org:v2", "SpicyLyrics", "spotify", "spotify",
                "4bf5ef4dfd96066b179fbbb34f240e98a6b85e1c362d2f34a5cf51b8b35a45ac");
        assertPinnedSource("spicy_org", "", "spicy_lyrics", "spicy_lyrics",
                "fa9b04de0503738f76c9e6ede8a2d834560536e72542442805101774a60bfab6");
        assertPinnedSource("spicy_org", "", "unrecognized", "unknown",
                "6b2ac5b4c98555ac5541abdf9b38ccf8d4062256afc0545de49b72745819c326");

        String standardDigest = "efda6e815df8e3c4ffeaa829f1f860986d361536e2ee33014c0e35b522f48cf7";
        assertPinnedSource("apple_music_cache", "Apple Music", null, "apple_music", standardDigest);
        assertPinnedSource("spotify_native_model:lyrics_view", "Spotify", null, "spotify", standardDigest);
        assertPinnedSource("amll_ttml", "", null, "amll", standardDigest);
        assertPinnedSource("lrclib", "", null, "lrclib", standardDigest);
        assertPinnedSource("qq_music", "", null, "qq", standardDigest);
        assertPinnedSource("netease", "", null, "netease", standardDigest);
        assertPinnedSource("local_file", "", null, "local", standardDigest);
        assertPinnedSource("musixmatch", "Musixmatch", null, "unknown", standardDigest);
    }

    private static void assertPinnedSource(String fetchSource, String provider, String orgSource,
                                           String expectedUpstream, String expectedDigest) {
        LyricsDocument doc = document("ichi");
        doc.fetchSource = fetchSource;
        doc.provider = provider;
        doc.spicyOrgSource = orgSource;
        assertEquals(expectedUpstream, CatalogSource.upstream(doc));
        assertEquals(expectedUpstream, SpicyOrgPolicy.upstreamSource(doc));
        assertEquals(expectedUpstream, SpicyOrgPolicy.upstreamSource(fetchSource, provider, orgSource));
        CanonicalBase base = CanonicalBase.fromDocument("spotify:track:a", doc);
        assertEquals(expectedUpstream, base.upstreamSource);
        assertEquals(expectedDigest, base.digest);
    }

    @Test
    public void unreadableOrForeignSchemaRecordsDecodeToNothing() {
        assertNull(CanonicalSourceCodec.decode(null));
        assertNull(CanonicalSourceCodec.decode(""));
        assertNull(CanonicalSourceCodec.decode("not json"));
        assertNull(CanonicalSourceCodec.decode("{\"schema\":999,\"lines\":[]}"));
        assertNull(CanonicalSourceCodec.decode(
                CanonicalSourceCodec.encode(new LyricsDocument(), 1, "d", 0L)));
    }

    // --- helpers ------------------------------------------------------------

    private static LyricsDocument document(String... texts) {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = "track";
        doc.language = "ja";
        doc.type = "Line";
        long at = 0L;
        for (String text : texts) {
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = at;
            line.endMs = at + 1000L;
            at += 1000L;
            doc.lines.add(line);
        }
        return doc;
    }

    private static SyllableSegment syllable(String spanId, String text, long startMs, long endMs,
                                            boolean providerPartOfWord) {
        SyllableSegment segment = new SyllableSegment();
        segment.spanId = spanId;
        segment.text = text;
        segment.startMs = startMs;
        segment.endMs = endMs;
        segment.providerPartOfWord = providerPartOfWord ? Boolean.TRUE : null;
        return segment;
    }
}
