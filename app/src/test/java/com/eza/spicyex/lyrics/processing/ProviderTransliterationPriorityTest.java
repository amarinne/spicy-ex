package com.eza.spicyex.lyrics.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.CatalogSource.MatchMethod;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;
import com.eza.spicyex.lyrics.CatalogSource.TimingLevel;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SecondaryDisplayText;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.ai.AiHttpTestControl;
import com.eza.spicyex.lyrics.ai.AiRecordStores;
import com.eza.spicyex.lyrics.ai.AiSettings;
import com.eza.spicyex.lyrics.ai.FakeAiRecordStore;
import com.eza.spicyex.lyrics.catalog.CatalogAdapters;
import com.eza.spicyex.lyrics.catalog.CatalogCandidate;
import com.eza.spicyex.lyrics.catalog.CatalogCodec;
import com.eza.spicyex.lyrics.catalog.LyricsCatalog;
import com.eza.spicyex.lyrics.language.LyricsLocalRomanizer;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.lyrics.language.SpicyRomanizer;
import com.eza.spicyex.lyrics.providers.LyricsParser;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.CanonicalSourceCodec;
import com.eza.spicyex.lyrics.session.DerivedLayerArtifact;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerState;
import com.eza.spicyex.lyrics.session.LayerStatus;
import com.eza.spicyex.lyrics.session.LegacyDocumentComposer;
import com.eza.spicyex.lyrics.session.LyricSession;
import com.eza.spicyex.lyrics.session.SoundArtifact;
import com.eza.spicyex.settings.AiCredentialStore;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Verifies that Spicy's local reading engines and Off-withhold policies take priority over
 * provider-supplied transliteration across fresh Apple Music parses, already-cached SQLite
 * catalog entries, {@link LyricsSoundLane}, and {@link LegacyDocumentComposer}, while preserving
 * provider transliteration fallback for scripts without a local engine.
 */
public final class ProviderTransliterationPriorityTest {
    private static final long WAIT_MS = 5_000L;
    private static final SpotifyTrack TRACK = new SpotifyTrack(
            "Song", "Artist", "Album", "spotify:track:krpriority123456789012",
            0, "", 0, null, 180_000L, false);

    private FakeAndroidContext context;
    private AiSettings aiSettings;
    private FakeAiRecordStore recordStore;
    private ExecutorService laneExecutor;
    private ExecutorService networkWorkers;
    private ExecutorService aiExecutor;
    private OkHttpClient http;

    @Before public void setUp() throws Exception {
        context = new FakeAndroidContext();
        SettingsStore settingsStore = new SettingsStore(context);
        settingsStore.put(Settings.TRANSLITERATION_ENABLED, true);
        settingsStore.put(Settings.AI_ENABLED, false);
        aiSettings = new AiSettings(settingsStore,
                new AiCredentialStore(context, new IdentityCipher()));
        recordStore = new FakeAiRecordStore();
        laneExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "sound-priority"));
        networkWorkers = Executors.newSingleThreadExecutor(r -> new Thread(r, "sound-priority-net"));
        aiExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "sound-priority-ai"));
        http = new OkHttpClient();
        AiRecordStores.installFactoryForTest((Context ignored) -> recordStore);
        AiHttpTestControl.install(401);
    }

    @After public void tearDown() throws Exception {
        laneExecutor.shutdownNow();
        networkWorkers.shutdownNow();
        aiExecutor.shutdownNow();
        AiRecordStores.installFactoryForTest(null);
        AiHttpTestControl.restore();
    }

    @Test public void freshAppleMusicKoreanPayloadUsesSpicyEngineAcrossModesAndNeverLeaksProvider()
            throws Exception {
        LyricsParser parser = new LyricsParser((ctx, doc) ->
                LyricsDocumentProcessor.finalizeParsedDocument(ctx, doc, 1));
        LyricsDocument parsed = parser.parseSpicyLyrics(null, TRACK,
                appleKoreanSyllablePayload().toString(), false);

        // Fresh parse strips provider KR translit from both lead and background lines so initial
        // publishSeat never flashes Apple Music's transliteration before SoundLane settles.
        assertEquals("", parsed.lines.get(0).romanizedText);
        assertEquals(1, parsed.lines.get(0).backgroundLines.size());
        assertEquals("", parsed.lines.get(0).backgroundLines.get(0).romanizedText);

        LyricSession initialSession = LyricSession.of(
                CanonicalBase.fromDocument(TRACK.uri, parsed), 1);
        LyricsDocument initialProjection = LegacyDocumentComposer.compose(parsed, initialSession);
        assertEquals("", initialProjection.lines.get(0).romanizedText);
        assertEquals("", initialProjection.lines.get(0).backgroundLines.get(0).romanizedText);

        // Korean RR Pronunciation: Spicy engine produces reading (not Apple Music's sentinel).
        RomanizationOptions rrPron = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.RR_PRONUNCIATION.value, false, "Russian", false);
        LyricsDocument rrComposed = runSoundAndCompose(parsed, rrPron);
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("한국어 사랑해",
                KoreanDisplayMode.RR_PRONUNCIATION).display,
                displayedReading(rrComposed.lines.get(0)));
        assertFalse(displayedReading(rrComposed.lines.get(0)).contains("apple"));
        assertEquals("", rrComposed.lines.get(0).backgroundLines.get(0).romanizedText);

        // Korean VN Pronunciation: Spicy VN engine output wins.
        RomanizationOptions vnPron = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.VN_PRONUNCIATION.value, false, "Russian", false);
        LyricsDocument vnComposed = runSoundAndCompose(parsed, vnPron);
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("한국어 사랑해",
                KoreanDisplayMode.VN_PRONUNCIATION).display,
                displayedReading(vnComposed.lines.get(0)));

        // Korean Word Translit: hyphenated spelling output wins.
        RomanizationOptions wordTranslit = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.WORD_TRANSLIT.value, false, "Russian", false);
        LyricsDocument wordComposed = runSoundAndCompose(parsed, wordTranslit);
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("한국어 사랑해",
                KoreanDisplayMode.WORD_TRANSLIT).display,
                displayedReading(wordComposed.lines.get(0)));

        // Korean Off: withheld everywhere — no Sound artifact and zero provider text leak.
        RomanizationOptions krOff = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.OFF.value, false, "Russian", false);
        LyricsDocument offComposed = runSoundAndCompose(parsed, krOff);
        assertEquals("", displayedReading(offComposed.lines.get(0)));
        assertEquals("", offComposed.lines.get(0).backgroundLines.get(0).romanizedText);
    }

    @Test public void alreadyCachedCatalogKoreanCandidateDiscardsStoredProviderTransliteration()
            throws Exception {
        // Simulate an already-stored SQLite catalog row persisted before this fix, whose
        // provider_transliteration column still contains Apple Music's Korean romanization.
        LyricsDocument canonical = simpleDocument("ko", "한국어", "사랑해요");
        CanonicalBase base = CanonicalBase.fromDocument(TRACK.uri, canonical);
        String normalized = CanonicalSourceCodec.encode(canonical, 1, base.digest, 1_000L, "");
        CatalogCandidate cached = new CatalogCandidate(
                "cand-apple-kr", "krpriority123456789012", SourceId.APPLE, "am-1",
                MatchMethod.EXACT_SPOTIFY_ID, 0.9, 0L, TimingLevel.SYLLABLE, true, true,
                false, true, false, false, false, base.digest, normalized,
                CatalogCodec.encodeProviderTransliteration(
                        Arrays.asList("apple-hangugeo", "apple-saranghaeyo")),
                new byte[0], CanonicalSourceCodec.SCHEMA_VERSION,
                CatalogAdapters.APPLE_ADAPTER_REVISION, 1_000L);

        CanonicalSourceCodec.Record decoded = LyricsCatalog.decode(cached);
        assertNotNull(decoded);
        LyricsDocument doc = decoded.document;
        LyricsDocumentProcessor.finalizeParsedDocument(null, doc, 1);

        assertEquals("", doc.lines.get(0).romanizedText);
        assertEquals("", doc.lines.get(1).romanizedText);

        RomanizationOptions vnPron = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.VN_PRONUNCIATION.value, false, "Russian", false);
        LyricsDocument vnComposed = runSoundAndCompose(doc, vnPron);
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("한국어",
                KoreanDisplayMode.VN_PRONUNCIATION).display,
                displayedReading(vnComposed.lines.get(0)));
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("사랑해요",
                KoreanDisplayMode.VN_PRONUNCIATION).display,
                displayedReading(vnComposed.lines.get(1)));

        RomanizationOptions krOff = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.OFF.value, false, "Russian", false);
        LyricsDocument offComposed = runSoundAndCompose(doc, krOff);
        assertEquals("", displayedReading(offComposed.lines.get(0)));
        assertEquals("", displayedReading(offComposed.lines.get(1)));
    }

    @Test public void localEngineOverridesPrepopulatedProviderTranslitForKoreanCyrillicAndGreek()
            throws Exception {
        // Direct-caller boundary: even when a document enters SoundLane / LegacyDocumentComposer
        // with provider romanizedText already set on local-engine scripts, Spicy's engine wins
        // and Off / unsettled composition strips the provider text.
        LyricsDocument krDoc = simpleDocument("ko", "한국어");
        krDoc.lines.get(0).romanizedText = "apple-hangug-eo";
        BackgroundLine krBg = new BackgroundLine();
        krBg.text = "사랑해";
        krBg.romanizedText = "apple-bg-saranghae";
        krDoc.lines.get(0).backgroundLines.add(krBg);

        assertTrue(LyricsLocalRomanizer.shouldLocalRomanize(
                true, "pinyin", krDoc, krDoc.lines.get(0), "한국어"));
        LyricsDocument krInitial = LegacyDocumentComposer.compose(
                krDoc, LyricSession.of(CanonicalBase.fromDocument(TRACK.uri, krDoc), 1));
        assertEquals("", krInitial.lines.get(0).romanizedText);
        assertEquals("", krInitial.lines.get(0).backgroundLines.get(0).romanizedText);

        LyricsDocument krComposed = runSoundAndCompose(krDoc, new RomanizationOptions(
                "pinyin", KoreanDisplayMode.RR_PRONUNCIATION.value, false, "Russian", false));
        assertEquals(SpicyRomanizer.romanizeKoreanForDisplay("한국어",
                KoreanDisplayMode.RR_PRONUNCIATION).display,
                displayedReading(krComposed.lines.get(0)));

        // Cyrillic: Ukrainian mode produces "hora" (not provider "apple-gora"); Off emits "".
        LyricsDocument ruDoc = simpleDocument("uk", "гора");
        ruDoc.lines.get(0).romanizedText = "apple-gora";
        assertTrue(LyricsLocalRomanizer.shouldLocalRomanize(
                true, "pinyin", ruDoc, ruDoc.lines.get(0), "гора"));
        LyricsDocument ukComposed = runSoundAndCompose(ruDoc, new RomanizationOptions(
                "pinyin", KoreanDisplayMode.RR_STANDARD.value, false,
                SpicyRomanizer.CYRILLIC_UKRAINIAN, false));
        assertEquals("hora", displayedReading(ukComposed.lines.get(0)));

        LyricsDocument cyrOffComposed = runSoundAndCompose(ruDoc, new RomanizationOptions(
                "pinyin", KoreanDisplayMode.RR_STANDARD.value, false, "Off", false));
        assertEquals("", displayedReading(cyrOffComposed.lines.get(0)));

        // Greek: local Greek engine overrides provider transliteration.
        LyricsDocument elDoc = simpleDocument("el", "Γειά σου");
        elDoc.lines.get(0).romanizedText = "apple-yia-sou";
        assertTrue(LyricsLocalRomanizer.shouldLocalRomanize(
                true, "pinyin", elDoc, elDoc.lines.get(0), "Γειά σου"));
        LyricsDocument elComposed = runSoundAndCompose(elDoc, RomanizationOptions.DEFAULTS);
        assertEquals(SpicyRomanizer.romanizeGreek("Γειά σου"),
                displayedReading(elComposed.lines.get(0)));
    }

    @Test public void nonLocalFallbackScriptsPreserveProviderTransliterationAcrossFreshAndCatalogLoads()
            throws Exception {
        LyricsParser parser = new LyricsParser((ctx, doc) ->
                LyricsDocumentProcessor.finalizeParsedDocument(ctx, doc, 1));
        LyricsDocument parsed = parser.parseSpicyLyrics(null, TRACK,
                appleNonLocalFallbackPayload().toString(), false);

        assertEquals("sawatdi", parsed.lines.get(0).romanizedText);
        assertEquals("sawatdi-bg", parsed.lines.get(0).backgroundLines.get(0).romanizedText);
        assertEquals("marhaban", parsed.lines.get(1).romanizedText);
        assertEquals("namaste", parsed.lines.get(2).romanizedText);
        // Mixed KR line in the same payload is still stripped.
        assertEquals("", parsed.lines.get(3).romanizedText);

        // Catalog round-trip preserves Thai/Arabic/Indic fallback while stripping Korean.
        CatalogCandidate candidate = CatalogAdapters.buildCandidate(SourceId.APPLE, TRACK,
                parsed, MatchMethod.EXACT_SPOTIFY_ID, "am-fallback", "",
                CatalogAdapters.APPLE_ADAPTER_REVISION, 1_000L);
        assertNotNull(candidate);
        assertTrue(candidate.hasProviderTransliteration);
        CanonicalSourceCodec.Record decoded = LyricsCatalog.decode(candidate);
        assertNotNull(decoded);
        LyricsDocument restored = decoded.document;
        LyricsDocumentProcessor.finalizeParsedDocument(null, restored, 1);

        assertEquals("sawatdi", restored.lines.get(0).romanizedText);
        assertEquals("marhaban", restored.lines.get(1).romanizedText);
        assertEquals("namaste", restored.lines.get(2).romanizedText);
        assertEquals("", restored.lines.get(3).romanizedText);

        // With Korean Off, Thai/Arabic/Indic fallback survives SoundLane + LegacyDocumentComposer
        // while the Korean row remains withheld.
        RomanizationOptions krOff = new RomanizationOptions(
                "pinyin", KoreanDisplayMode.OFF.value, false, "Off", false);
        LyricsDocument composed = runSoundAndCompose(restored, krOff);
        assertEquals("sawatdi", displayedReading(composed.lines.get(0)));
        assertEquals("marhaban", displayedReading(composed.lines.get(1)));
        assertEquals("namaste", displayedReading(composed.lines.get(2)));
        assertEquals("", displayedReading(composed.lines.get(3)));
        assertFalse(SpicyTextDetection.allowsProviderTransliteration("안녕하세요", "annyeonghaseyo"));
        assertTrue(SpicyTextDetection.allowsProviderTransliteration("สวัสดี", "sawatdi"));
    }

    private LyricsDocument runSoundAndCompose(LyricsDocument canonical, RomanizationOptions opts)
            throws Exception {
        ArtifactCallback callback = new ArtifactCallback();
        newLane().start(canonical.trackId, 1, canonical, true, opts, null, canonical.language,
                false, (id, generation, snapshot) -> true, callback);
        SoundArtifact artifact = callback.await();

        LyricSession session = LyricSession.of(CanonicalBase.fromDocument(TRACK.uri, canonical), 1);
        LayerState sound = artifact == null
                ? LayerState.absent(LayerKind.SOUND)
                : LayerState.absent(LayerKind.SOUND).withArtifact(LayerStatus.READY, artifact, "run");
        return LegacyDocumentComposer.compose(canonical, session.withSound(sound));
    }

    private LyricsSoundLane newLane() {
        return new LyricsSoundLane(context, http, laneExecutor, networkWorkers,
                aiExecutor, 1, Runnable::run, () -> 1_000L, ctx -> aiSettings);
    }

    private static String displayedReading(LyricsLine line) {
        LyricsDocument doc = new LyricsDocument();
        doc.lines.add(LyricsLine.copyOf(line));
        LyricTimeline.applySyncedRows(doc);
        return doc.appliedLines.isEmpty() ? "" : SecondaryDisplayText.reading(doc.appliedLines.get(0));
    }

    private static LyricsDocument simpleDocument(String language, String... texts) {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = "krpriority123456789012";
        doc.language = language;
        doc.type = "Line";
        doc.durationMs = 180_000L;
        doc.romanizationPending = true;
        for (int i = 0; i < texts.length; i++) {
            LyricsLine line = new LyricsLine();
            line.text = texts[i];
            line.startMs = (i + 1) * 1_000L;
            line.endMs = (i + 1) * 1_000L + 900L;
            doc.lines.add(line);
        }
        doc.detectedScripts.addAll(SpicyTextDetection.detectPresentScripts(
                LyricsDocumentProcessor.collectText(doc), doc.language, ""));
        return doc;
    }

    private static JsonObject appleKoreanSyllablePayload() {
        JsonArray leadSyllables = new JsonArray();
        leadSyllables.add(syllable("한국어 ", "apple-hangugeo", false, 1.0, 2.0));
        leadSyllables.add(syllable("사랑해", "apple-saranghae", false, 2.0, 3.0));

        JsonObject lead = new JsonObject();
        lead.addProperty("Text", "한국어 사랑해");
        lead.addProperty("TransliteratedText", "apple-hangugeo apple-saranghae");
        lead.addProperty("StartTime", 1.0);
        lead.addProperty("EndTime", 3.0);
        lead.add("Syllables", leadSyllables);

        JsonArray bgSyllables = new JsonArray();
        bgSyllables.add(syllable("사랑해", "apple-bg-saranghae", false, 2.2, 3.0));
        JsonObject bg = new JsonObject();
        bg.addProperty("Text", "사랑해");
        bg.addProperty("TransliteratedText", "apple-bg-saranghae");
        bg.addProperty("StartTime", 2.2);
        bg.addProperty("EndTime", 3.0);
        bg.add("Syllables", bgSyllables);
        JsonArray backgrounds = new JsonArray();
        backgrounds.add(bg);

        JsonObject vocal = new JsonObject();
        vocal.addProperty("Type", "Vocal");
        vocal.add("Lead", lead);
        vocal.add("Background", backgrounds);

        JsonArray content = new JsonArray();
        content.add(vocal);

        JsonObject data = new JsonObject();
        data.addProperty("Type", "Syllable");
        data.addProperty("Language", "ko");
        data.addProperty("source", "aml");
        data.add("Content", content);
        return queryResponse(data);
    }

    private static JsonObject appleNonLocalFallbackPayload() {
        JsonArray content = new JsonArray();

        JsonArray thSyllables = new JsonArray();
        thSyllables.add(syllable("สวัสดี", "sawatdi", false, 1.0, 2.0));
        JsonObject thLead = new JsonObject();
        thLead.addProperty("Text", "สวัสดี");
        thLead.addProperty("TransliteratedText", "sawatdi");
        thLead.addProperty("StartTime", 1.0);
        thLead.addProperty("EndTime", 2.0);
        thLead.add("Syllables", thSyllables);
        JsonArray thBgSyllables = new JsonArray();
        thBgSyllables.add(syllable("สวัสดี", "sawatdi-bg", false, 1.5, 2.0));
        JsonObject thBg = new JsonObject();
        thBg.addProperty("Text", "สวัสดี");
        thBg.addProperty("StartTime", 1.5);
        thBg.addProperty("EndTime", 2.0);
        thBg.add("Syllables", thBgSyllables);
        JsonArray thBgs = new JsonArray();
        thBgs.add(thBg);
        JsonObject thVocal = new JsonObject();
        thVocal.addProperty("Type", "Vocal");
        thVocal.add("Lead", thLead);
        thVocal.add("Background", thBgs);
        content.add(thVocal);

        content.add(singleSyllableVocal("مرحبا", "marhaban", 3.0, 4.0));
        content.add(singleSyllableVocal("नमस्ते", "namaste", 5.0, 6.0));
        content.add(singleSyllableVocal("안녕하세요", "apple-annyeonghaseyo", 7.0, 8.0));

        JsonObject data = new JsonObject();
        data.addProperty("Type", "Syllable");
        data.addProperty("Language", "th");
        data.addProperty("source", "aml");
        data.add("Content", content);
        return queryResponse(data);
    }

    private static JsonObject singleSyllableVocal(String text, String translit,
                                                  double start, double end) {
        JsonArray syllables = new JsonArray();
        syllables.add(syllable(text, translit, false, start, end));
        JsonObject lead = new JsonObject();
        lead.addProperty("Text", text);
        lead.addProperty("TransliteratedText", translit);
        lead.addProperty("StartTime", start);
        lead.addProperty("EndTime", end);
        lead.add("Syllables", syllables);
        JsonObject vocal = new JsonObject();
        vocal.addProperty("Type", "Vocal");
        vocal.add("Lead", lead);
        return vocal;
    }

    private static JsonObject syllable(String text, String translit, boolean partOfWord,
                                       double start, double end) {
        JsonObject object = new JsonObject();
        object.addProperty("Text", text);
        object.addProperty("TransliteratedText", translit);
        object.addProperty("IsPartOfWord", partOfWord);
        object.addProperty("StartTime", start);
        object.addProperty("EndTime", end);
        return object;
    }

    private static JsonObject queryResponse(JsonObject data) {
        JsonObject result = new JsonObject();
        result.addProperty("httpStatus", 200);
        result.addProperty("format", "json");
        result.add("data", data);
        JsonObject query = new JsonObject();
        query.addProperty("operationId", "0");
        query.add("result", result);
        JsonArray queries = new JsonArray();
        queries.add(query);
        JsonObject root = new JsonObject();
        root.add("queries", queries);
        return root;
    }

    private static final class ArtifactCallback implements LyricsSecondaryProcessor.Callback {
        private final AtomicReference<SoundArtifact> artifact = new AtomicReference<>();
        private final CountDownLatch settled = new CountDownLatch(1);

        @Override public void rerender(LayerKind layer, DerivedLayerArtifact partial,
                                       String message) {
        }

        @Override public void progress(String message) {
        }

        @Override public void complete(LayerKind layer, DerivedLayerArtifact completed,
                                       LayerFailure failure, String message, int changed) {
            if (completed instanceof SoundArtifact) {
                artifact.set((SoundArtifact) completed);
            }
            settled.countDown();
        }

        SoundArtifact await() throws Exception {
            assertTrue("expected Sound lane completion",
                    settled.await(WAIT_MS, TimeUnit.MILLISECONDS));
            return artifact.get();
        }
    }

    private static final class IdentityCipher implements AiCredentialStore.Cipher {
        @Override public String encrypt(String plaintext) { return plaintext; }
        @Override public String decrypt(String ciphertext) { return ciphertext; }
        @Override public void clear() {}
    }
}
