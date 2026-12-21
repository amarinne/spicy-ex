package com.eza.spicyex.lyrics.language;


import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.language.SpicyRomanizer;
import com.eza.spicyex.lyrics.SpicyTextDetection;

import static org.junit.Assert.assertEquals;

import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.eza.spicyex.lyrics.reading.DefaultCanonicalLineBuilder;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParagraphProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParsedLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingAnnotation;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingUnitKind;
import com.eza.spicyex.lyrics.reading.ReadingModels.SourceSpan;

public class KoreanReadingProcessorTest {
    private JsonObject fixture() {
        return JsonParser.parseReader(new InputStreamReader(getClass().getClassLoader()
                .getResourceAsStream("lyrics-reading/v1/camouflage-provider.json"))).getAsJsonObject();
    }

    private ParsedLine parsedLine(JsonObject raw) {
        List<SourceSpan> spans = new ArrayList<>();
        JsonArray tuples = raw.getAsJsonArray("spans");
        for (int i = 0; i < tuples.size(); i++) {
            JsonArray span = tuples.get(i).getAsJsonArray();
            spans.add(new SourceSpan(raw.get("id").getAsString() + "-s" + i,
                    span.get(0).getAsString(), span.get(0).getAsString(), span.get(2).getAsLong(),
                    span.get(3).getAsLong(), span.get(1).getAsBoolean(), null));
        }
        return new ParsedLine(raw.get("id").getAsString(),
                raw.getAsJsonObject("expected").get("canonicalText").getAsString(), spans, null,
                ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
    }

    @Test
    public void joinedDisplayComesFromTimedUnitsInAllModes() {
        DefaultCanonicalLineBuilder builder = new DefaultCanonicalLineBuilder();
        JsonArray lines = fixture().getAsJsonArray("lines");
        for (int i = 0; i < lines.size(); i++) {
            CanonicalLine canonical = builder.build(parsedLine(lines.get(i).getAsJsonObject()));
            if (!SpicyTextDetection.itemKoreanTest(canonical.text)) continue;
            for (KoreanDisplayMode mode : KoreanDisplayMode.values()) {
                ReadingAnnotation annotation = KoreanReadingProcessor.annotate(canonical, mode);
                assertEquals(canonical.lineId + ":" + mode,
                        SpicyRomanizer.romanizeKoreanForDisplay(canonical.text, mode).display,
                        KoreanReadingProcessor.join(annotation));
                assertEquals(canonical.spanMappings.size(), annotation.units.size());
            }
        }
    }

    @Test
    public void mixedEnglishIsPassthroughAndOrdered() {
        JsonArray lines = fixture().getAsJsonArray("lines");
        JsonObject raw = null;
        for (int i = 0; i < lines.size(); i++) if ("camouflage-29".equals(lines.get(i).getAsJsonObject().get("id").getAsString())) raw = lines.get(i).getAsJsonObject();
        CanonicalLine canonical = new DefaultCanonicalLineBuilder().build(parsedLine(raw));
        ReadingAnnotation annotation = KoreanReadingProcessor.annotate(canonical, KoreanDisplayMode.VN_PRONUNCIATION);
        assertEquals("jujo opssi da, Probably delete it", KoreanReadingProcessor.join(annotation));
        assertEquals(ReadingUnitKind.PASSTHROUGH, annotation.units.get(annotation.units.size() - 1).kind);
    }

    @Test
    public void unicodeAndMultiCharWhitespacePreserveCodePointCountWithoutCrash() {
        assertEquals("사랑\u3000해", SpicyKoreanG2P.pronounceHangulForDisplay("사랑\u3000해"));
        assertEquals("사랑\u2028해", SpicyKoreanG2P.pronounceHangulForDisplay("사랑\u2028해"));
        assertEquals("사랑\n해", SpicyKoreanG2P.pronounceHangulForDisplay("사랑\n해"));
        assertEquals("사랑\r\n해", SpicyKoreanG2P.pronounceHangulForDisplay("사랑\r\n해"));

        for (String text : new String[]{"사랑\u2028해", "사랑\n해", "사랑\r\n해", "사랑\u3000해"}) {
            int expectedCps = text.codePointCount(0, text.length());
            for (KoreanDisplayMode mode : new KoreanDisplayMode[]{
                    KoreanDisplayMode.RR_PRONUNCIATION, KoreanDisplayMode.VN_PRONUNCIATION}) {
                List<String> pieces = SpicyRomanizer.romanizeKoreanDisplayPieces(text, mode);
                assertEquals(text + ":" + mode, expectedCps, pieces.size());

                com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping mapping =
                        new com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping(
                                "0", new com.eza.spicyex.lyrics.reading.ReadingModels.TextRange(0, expectedCps));
                CanonicalLine canonical = new CanonicalLine("ws-line", text,
                        Collections.singletonList(mapping), Collections.emptyList(), Collections.emptyList());
                ReadingAnnotation annotation = KoreanReadingProcessor.annotate(canonical, mode);
                assertEquals(1, annotation.units.size());
                assertEquals(SpicyRomanizer.romanizeKoreanForDisplay(text, mode).display,
                        KoreanReadingProcessor.join(annotation));
            }
        }
    }

    @Test
    public void lDependentNounTensificationAlignsWithHyphensAndDisplay() {
        String[] samples = {
                "한국에서 할 수 있어",
                "볼 것",
                "갈 때",
                "할 거야"
        };
        for (String text : samples) {
            int cps = text.codePointCount(0, text.length());
            com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping mapping =
                    new com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping(
                            "0", new com.eza.spicyex.lyrics.reading.ReadingModels.TextRange(0, cps));
            CanonicalLine canonical = new CanonicalLine("ldep", text,
                    Collections.singletonList(mapping), Collections.emptyList(), Collections.emptyList());
            for (KoreanDisplayMode mode : new KoreanDisplayMode[]{
                    KoreanDisplayMode.RR_PRONUNCIATION, KoreanDisplayMode.VN_PRONUNCIATION}) {
                String expectedDisplay = SpicyRomanizer.romanizeKoreanForDisplay(text, mode).display;
                ReadingAnnotation annotation = KoreanReadingProcessor.annotate(canonical, mode);
                assertEquals(text + ":" + mode, expectedDisplay, KoreanReadingProcessor.join(annotation));

                com.eza.spicyex.lyrics.LyricsLine line = new com.eza.spicyex.lyrics.LyricsLine();
                line.text = text;
                line.startMs = 0L;
                line.endMs = 1000L;
                com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan plan =
                        ReadingPlanFactory.korean(line, mode);
                assertEquals(text + ":" + mode + " plan", expectedDisplay, plan.joinedDisplayText);
            }
        }
        assertEquals("han-gugeseo hal-ssu isseo",
                SpicyRomanizer.romanizeKoreanForDisplay("한국에서 할 수 있어",
                        KoreanDisplayMode.RR_PRONUNCIATION).display);
        assertEquals("hal kkeoya",
                SpicyRomanizer.romanizeKoreanForDisplay("할 거야",
                        KoreanDisplayMode.RR_PRONUNCIATION).display);
    }
}
