package com.eza.spicyex.lyrics;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.language.ChineseOutputStyle;
import com.eza.spicyex.lyrics.language.ChineseSongGuess;
import com.eza.spicyex.lyrics.language.EzaChineseRomanizer;
import com.eza.spicyex.lyrics.language.MandarinReadings;
import com.eza.spicyex.lyrics.language.ReadingPlanFactory;
import com.eza.spicyex.lyrics.language.SpicyJapaneseChineseProcessor;
import com.eza.spicyex.lyrics.language.SpicyKoreanG2P;
import com.eza.spicyex.lyrics.language.SpicyRomanizer;
import com.eza.spicyex.lyrics.language.mandarin.MandarinEza;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReader;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.providers.LyricsParser;
import com.eza.spicyex.lyrics.reading.CodePointRanges;
import com.eza.spicyex.lyrics.reading.DefaultCanonicalLineBuilder;
import com.eza.spicyex.lyrics.reading.DefaultRenderPlanBuilder;
import com.eza.spicyex.lyrics.reading.JapaneseReading;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParagraphProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParsedLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;
import com.eza.spicyex.lyrics.reading.ReadingModels.SourceSpan;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.Digests;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;

import org.junit.Test;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Parity and concurrency regression tests for streaming parse and song-pipeline fast paths. */
public class OptimizationParityTest {

    @Test
    public void fastNfkcIdentityRangesAreNormalizedAndClean() {
        for (int cp = 0; cp <= 0xFFFF; cp++) {
            char c = (char) cp;
            boolean accepted = (c >= 0x20 && c <= 0x7E)
                    || (c >= 0x4E00 && c <= 0x9FFF)
                    || (c >= 0x3041 && c <= 0x3096)
                    || (c >= 0x30A1 && c <= 0x30FA)
                    || c == 0x30FC
                    || (c >= 0xAC00 && c <= 0xD7A3)
                    || (c >= 0x0410 && c <= 0x044F)
                    || c == 0x3001 || c == 0x3002
                    || (c >= 0x300C && c <= 0x300F);
            if (!accepted) continue;
            String s = String.valueOf(c);
            assertTrue("Expected NFKC-normalized for U+" + Integer.toHexString(cp),
                    Normalizer.isNormalized(s, Normalizer.Form.NFKC));
            assertEquals("Expected cleanInvisibles identity for U+" + Integer.toHexString(cp),
                    s, CodePointRanges.cleanInvisiblesPreserveEdges(s));
        }
    }

    @Test
    public void streamingParserMatchesDomParserBitExactly() throws Exception {
        FakeAndroidContext ctx = new FakeAndroidContext();
        SpotifyTrack track = new SpotifyTrack("Parity", "Artist", "Album",
                "spotify:track:1234567890abcdef123456", 0L, "#000000", 0L, null, 180_000L, true);
        LyricsParser parser = new LyricsParser((c, doc) -> LyricsDocumentProcessor.finalizeParsedDocument(c, doc, 1));
        Method domMethod = LyricsParser.class.getDeclaredMethod(
                "parseSpicyDocumentDom", android.content.Context.class, SpotifyTrack.class,
                String.class, boolean.class, boolean.class);
        domMethod.setAccessible(true);

        String syllablePayload = "{"
                + "\"Type\":\"Syllable\",\"Language\":\"ja\",\"StartTime\":1.25,\"Source\":\"apple_music\","
                + "\"SongWriters\":[\"Alice\",\"Bob\",\"Alice\"],"
                + "\"Content\":["
                + "{\"Type\":\"Vocal\",\"OppositeAligned\":false,\"Lead\":{\"StartTime\":1.25,\"EndTime\":4.50,\"Syllables\":["
                + "{\"Text\":\"Hello\",\"StartTime\":1.25,\"EndTime\":1.80,\"IsPartOfWord\":false},"
                + "{\"Text\":\"world!\",\"StartTime\":1.85,\"EndTime\":2.50,\"IsPartOfWord\":false},"
                + "{\"Text\":\"1\",\"StartTime\":2.60,\"EndTime\":3.00,\"IsPartOfWord\":false},"
                + "{\"Text\":\"\\u4eba\",\"StartTime\":3.00,\"EndTime\":3.50,\"IsPartOfWord\":false},"
                + "{\"Text\":\"\\uD83C\\uDFB5\",\"StartTime\":3.60,\"EndTime\":4.50,\"IsPartOfWord\":false}"
                + "]},\"Background\":[{\"StartTime\":2.0,\"EndTime\":3.5,\"Syllables\":["
                + "{\"Text\":\"ooh\",\"StartTime\":2.0,\"EndTime\":2.7,\"IsPartOfWord\":true,\"TransliteratedText\":\"ooh\"},"
                + "{\"Text\":\"yeah\",\"StartTime\":2.7,\"EndTime\":3.5,\"IsPartOfWord\":false,\"TransliteratedText\":\"yeah\"}"
                + "]}]},"
                + "{\"Type\":\"Vocal\",\"OppositeAligned\":true,\"Lead\":{\"StartTime\":5.0,\"EndTime\":8.0,\"Syllables\":["
                + "{\"Text\":\"\\u660e\\u65e5\",\"StartTime\":5.0,\"EndTime\":6.0,\"IsPartOfWord\":true},"
                + "{\"Text\":\"\\u306e\\u7a7a\",\"StartTime\":6.0,\"EndTime\":8.0,\"IsPartOfWord\":false}"
                + "],\"TranslatedText\":\"Tomorrow's sky\",\"TranslationLanguage\":\"en\","
                + "\"JapaneseReading\":{\"sourceText\":\"\\u660e\\u65e5\\u306e\\u7a7a\",\"romaji\":\"ashita no sora\","
                + "\"furigana\":[{\"start\":0,\"end\":2,\"reading\":\"\\u3042\\u3057\\u305f\"}]}}}"
                + "]}";

        String envelopePayload = "{\"queries\":[{\"operationId\":\"0\",\"_notice\":\"ok\",\"result\":{"
                + "\"httpStatus\":200,\"format\":\"syllable\",\"data\":" + syllablePayload + "}}]}";

        String linePayload = "{\"Type\":\"Line\",\"Language\":\"ko\",\"StartTime\":0.5,\"Content\":["
                + "{\"Type\":\"Vocal\",\"Text\":\"\\uc624\\ub298 \\ubc24\",\"StartTime\":0.5,\"EndTime\":3.0,\"OppositeAligned\":false},"
                + "{\"Type\":\"Interlude\",\"StartTime\":3.5,\"EndTime\":9.0},"
                + "{\"Type\":\"Vocal\",\"Text\":\"\\ud558\\ub298\\uc5d0\",\"StartTime\":9.5,\"EndTime\":12.0,\"OppositeAligned\":true}"
                + "]}";

        String staticPayload = "{\"Type\":\"Static\",\"Language\":\"zh\",\"Lines\":["
                + "{\"Text\":\"\\u6211\\u4e5f\\u60f3\\u4f60\"},{\"Text\":\"\\u4f60\\u597d\\u4e16\\u754c\"}]}";

        for (String payload : Arrays.asList(syllablePayload, envelopePayload, linePayload, staticPayload)) {
            LyricsDocument streamed = parser.parseSpicyLyrics(ctx, track, payload, false);
            LyricsDocument dom = (LyricsDocument) domMethod.invoke(parser, ctx, track, payload, false, false);
            assertDocumentsEqual(dom, streamed);
        }
    }

    private static void assertDocumentsEqual(LyricsDocument expected, LyricsDocument actual) {
        assertEquals(expected.trackId, actual.trackId);
        assertEquals(expected.type, actual.type);
        assertEquals(expected.language, actual.language);
        assertEquals(expected.startTimeMs, actual.startTimeMs);
        assertEquals(expected.provider, actual.provider);
        assertEquals(expected.songWriters, actual.songWriters);
        assertEquals(expected.spicyEnvelopeNoticePresent, actual.spicyEnvelopeNoticePresent);
        assertEquals(expected.spicyQueryStatus, actual.spicyQueryStatus);
        assertEquals(expected.spicyFormat, actual.spicyFormat);
        assertEquals(expected.lines.size(), actual.lines.size());
        for (int i = 0; i < expected.lines.size(); i++) {
            LyricsLine el = expected.lines.get(i);
            LyricsLine al = actual.lines.get(i);
            assertEquals("line " + i + " text", el.text, al.text);
            assertEquals("line " + i + " startMs", el.startMs, al.startMs);
            assertEquals("line " + i + " endMs", el.endMs, al.endMs);
            assertEquals("line " + i + " oppositeAligned", el.oppositeAligned, al.oppositeAligned);
            assertEquals("line " + i + " interlude", el.interlude, al.interlude);
            assertEquals("line " + i + " romanizedText", el.romanizedText, al.romanizedText);
            assertEquals("line " + i + " translatedText", el.translatedText, al.translatedText);
            assertEquals("line " + i + " providerTranslatedText", el.providerTranslatedText, al.providerTranslatedText);
            assertEquals("line " + i + " syllables.size", el.syllables.size(), al.syllables.size());
            for (int s = 0; s < el.syllables.size(); s++) {
                SyllableSegment es = el.syllables.get(s);
                SyllableSegment as = al.syllables.get(s);
                assertEquals(es.spanId, as.spanId);
                assertEquals(es.text, as.text);
                assertEquals(es.sourceText, as.sourceText);
                assertEquals(es.startMs, as.startMs);
                assertEquals(es.endMs, as.endMs);
                assertEquals(es.boundaryAfter, as.boundaryAfter);
                assertEquals(es.boundaryProvenance, as.boundaryProvenance);
                assertEquals(es.partOfWord, as.partOfWord);
                assertEquals(es.canonicalStartCp, as.canonicalStartCp);
                assertEquals(es.canonicalEndCp, as.canonicalEndCp);
            }
            assertEquals("line " + i + " bg.size", el.backgroundLines.size(), al.backgroundLines.size());
            for (int b = 0; b < el.backgroundLines.size(); b++) {
                BackgroundLine eb = el.backgroundLines.get(b);
                BackgroundLine ab = al.backgroundLines.get(b);
                assertEquals(eb.text, ab.text);
                assertEquals(eb.startMs, ab.startMs);
                assertEquals(eb.endMs, ab.endMs);
                assertEquals(eb.romanizedText, ab.romanizedText);
                assertEquals(eb.providerTranslatedText, ab.providerTranslatedText);
            }
        }
        assertEquals(CanonicalBase.fromDocument(expected.trackId, expected).digest,
                CanonicalBase.fromDocument(actual.trackId, actual).digest);
        assertEquals(LyricsDocumentProcessor.publicationFingerprint(expected),
                LyricsDocumentProcessor.publicationFingerprint(actual));
    }

    @Test
    public void digestsStreamingHasherMatchesLegacySha256AcrossEdgeCases() throws Exception {
        StringBuilder large = new StringBuilder(9000);
        for (int i = 0; i < 600; i++) {
            large.append("row#").append(i).append("|君の声|🎵|");
        }
        String unpaired = "a\uD800b\uDC00c\uD83D\uDE00\uD800";
        for (String sample : Arrays.asList("", "abc", "今天我寒夜裡看雪飄過", unpaired, large.toString())) {
            byte[] legacyBytes = MessageDigest.getInstance("SHA-256")
                    .digest(sample.getBytes(StandardCharsets.UTF_8));
            StringBuilder legacyHex = new StringBuilder(64);
            for (byte b : legacyBytes) legacyHex.append(String.format(Locale.ROOT, "%02x", b));
            assertEquals(legacyHex.toString(), Digests.sha256(sample));
            Digests.Hasher hasher = Digests.startSha256();
            assertNotNull(hasher);
            int mid = sample.length() / 2;
            hasher.text(sample.substring(0, mid)).text(sample.substring(mid));
            // Note: split mid-surrogate pair would differ, so test non-surrogate split point.
            if (mid == 0 || !Character.isHighSurrogate(sample.charAt(mid - 1))) {
                assertEquals(legacyHex.toString(), hasher.finishHex());
            } else {
                hasher.finishHex();
            }
        }
    }

    @Test
    public void mandarinSingleCharEzaMatchesFullPipeline() {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);
        String[] samples = {
                "我", "你", "他", "的", "了", "得", "地", "着", "行", "长", "重", "发", "为",
                "只", "还", "乐", "一", "不", "臺", "爲", "發", "中", "好", "和", "会", "a", "，"
        };
        for (String ch : samples) {
            for (boolean tones : new boolean[]{true, false}) {
                String expected = MandarinEza.render(reader.read(ch), tones);
                String actual = reader.renderSingleCharEza(ch, tones);
                assertEquals("Mismatch for '" + ch + "' tones=" + tones, expected, actual);
            }
        }
    }

    @Test
    public void readingPlanFactoryFastCanonicalMatchesDefaultBuilder() {
        LyricsLine koLine = new LyricsLine();
        koLine.text = "신라의 달밤에 걷고 싶었던 그 길";
        koLine.startMs = 1000;
        koLine.endMs = 4000;
        String[] words = koLine.text.split(" ");
        for (int i = 0; i < words.length; i++) {
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = "s-" + i;
            seg.text = words[i];
            seg.sourceText = words[i];
            seg.startMs = 1000 + i * 500L;
            seg.endMs = seg.startMs + 450L;
            koLine.syllables.add(seg);
        }
        for (KoreanDisplayMode mode : new KoreanDisplayMode[]{
                KoreanDisplayMode.RR_STANDARD, KoreanDisplayMode.RR_PRONUNCIATION, KoreanDisplayMode.VN_PRONUNCIATION}) {
            RenderPlan plan = ReadingPlanFactory.korean(koLine, mode);
            assertNotNull(plan);
            assertTrue(DefaultRenderPlanBuilder.validate(plan).valid);
            List<SourceSpan> spans = new ArrayList<>();
            for (int i = 0; i < koLine.syllables.size(); i++) {
                SyllableSegment seg = koLine.syllables.get(i);
                spans.add(new SourceSpan(seg.spanId, seg.sourceText, seg.text, seg.startMs, seg.endMs, seg.providerPartOfWord, null));
            }
            CanonicalLine expected = new DefaultCanonicalLineBuilder().build(
                    new ParsedLine(plan.lineId, koLine.text, spans, null, ParagraphProvenance.UNAVAILABLE, Collections.emptyMap()));
            assertEquals(expected.spanMappings.size(), plan.sourceUnits.size());
            for (int i = 0; i < expected.spanMappings.size(); i++) {
                assertEquals(expected.spanMappings.get(i).canonicalRange.startCp, plan.sourceUnits.get(i).canonicalRange.startCp);
                assertEquals(expected.spanMappings.get(i).canonicalRange.endCp, plan.sourceUnits.get(i).canonicalRange.endCp);
            }
        }

        LyricsLine jpLine = new LyricsLine();
        jpLine.text = "明日の空を見上げて君の名を呼んだ";
        jpLine.startMs = 2000;
        jpLine.endMs = 5000;
        for (int i = 0; i < jpLine.text.length(); i++) {
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = "c-" + i;
            seg.text = jpLine.text.substring(i, i + 1);
            seg.sourceText = seg.text;
            seg.startMs = 2000 + i * 150L;
            seg.endMs = seg.startMs + 140L;
            jpLine.syllables.add(seg);
        }
        JapaneseReading jr = SpicyJapaneseChineseProcessor.analyzeJapaneseLine(jpLine.text, null);
        RenderPlan jpPlan = ReadingPlanFactory.japanese(jpLine, jr);
        assertNotNull(jpPlan);
        assertTrue(DefaultRenderPlanBuilder.validate(jpPlan).valid);
        assertEquals(jr.romaji, jpPlan.joinedDisplayText);
    }

    @Test
    public void concurrentExecutionMatchesSingleThreadedGoldenOutputs() throws Exception {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);

        final String mandLine = "换种生活 让自己变得快乐";
        final String cantoLine = "今天我寒夜裡看雪飄過";
        final String koLine = "한국어 발음 규칙을 자연스럽게 읽어줘";
        final List<String> guessSong = Arrays.asList(
                "今天我寒夜裡看雪飄過", "懷著冷卻了的心窩漂遠方", "風雨裡追趕霧裡分不清影蹤",
                "天空海闊你與我可會變", "多少次迎著冷眼與嘲笑", "從沒有放棄過心中的理想");

        final String expectedMand = MandarinEza.render(reader.read(mandLine), true);
        final String expectedCanto = SpicyJapaneseChineseProcessor.romanizeChineseLine(
                cantoLine, "jyutping-eza", true, ChineseOutputStyle.EZA);
        final String expectedEzaDirect = EzaChineseRomanizer.cantonese("gam1 tin1 ngo5 hon4 je6 leoi5", true);
        final String expectedKoStd = SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.RR_STANDARD).display;
        final String expectedKoPron = SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.RR_PRONUNCIATION).display;
        final String expectedKoVn = SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.VN_PRONUNCIATION).display;
        final String expectedG2p = SpicyKoreanG2P.romanize(koLine);
        final String expectedGuess = ChineseSongGuess.guess(guessSong).language;
        final String expectedDigest = Digests.sha256(mandLine + cantoLine + koLine);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                tasks.add(() -> {
                    for (int iter = 0; iter < 25; iter++) {
                        assertEquals(expectedMand, MandarinEza.render(reader.read(mandLine), true));
                        assertEquals(expectedCanto, SpicyJapaneseChineseProcessor.romanizeChineseLine(
                                cantoLine, "jyutping-eza", true, ChineseOutputStyle.EZA));
                        assertEquals(expectedEzaDirect, EzaChineseRomanizer.cantonese("gam1 tin1 ngo5 hon4 je6 leoi5", true));
                        assertEquals(expectedKoStd, SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.RR_STANDARD).display);
                        assertEquals(expectedKoPron, SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.RR_PRONUNCIATION).display);
                        assertEquals(expectedKoVn, SpicyRomanizer.romanizeKoreanForDisplay(koLine, KoreanDisplayMode.VN_PRONUNCIATION).display);
                        assertEquals(expectedG2p, SpicyKoreanG2P.romanize(koLine));
                        assertEquals(expectedGuess, ChineseSongGuess.guess(guessSong).language);
                        assertEquals(expectedDigest, Digests.sha256(mandLine + cantoLine + koLine));
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
