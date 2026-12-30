package com.eza.spicyex.lyrics.language;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import com.eza.spicyex.lyrics.reading.JapaneseReading;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** Mirrors tests/orthographic-readings.test.ts in japanese-lyrics-processor. */
public class JapaneseOrthographicReadingTest {
    @Test
    public void longMarkNeverResolvesToALemmaConsonantMora() {
        assertReading("聞いて", "kiite", "きい");
        assertReading("響いて", "hibiite", "ひびい");
        assertReading("引いて", "hiite", "ひい");
        assertReading("招いて", "maneite", "まねい");
        assertReading("煌めいて", "kirameite", "きらめい");
        assertReading("痛え", "itee", "いてえ");
        assertReading("先生", "sensei", "せんせい");
        assertReading("頬笑む", "hohoemu", "ほほえむ");
        assertReading("メーク", "meeku", "めーく");
        assertEquals("[0-1 き]", ruby("聞いて"));
    }

    @Test
    public void lemmaAlignmentSurvivesAnEarlierLongMark() {
        assertReading("大通り", "oodoori", "おおどおり");
        assertEquals("[0-1 おお, 1-2 どお]", ruby("大通り"));
        assertReading("金平糖", "konpeitou", "こんぺいとう");
    }

    @Test
    public void authoredLongMarkRepeatsEWhileAPhoneticOneSpellsEi() {
        assertEquals("nee", analyze("ねー").romaji);
        assertEquals("sugee", analyze("すげー").romaji);
        assertEquals("darou", analyze("だろー").romaji);
    }

    @Test
    public void readingsKeepOrthographicDzuAndDji() {
        assertEquals("[0-1 つづ]", ruby("続く"));
        assertEquals("[0-1 ちか]", ruby("近づく"));
        assertEquals("[0-1 はな, 1-2 ぢ]", ruby("鼻血"));
        assertEquals("[0-1 かた, 1-2 づ]", ruby("片付けて"));
        assertEquals("[0-1 つまず]", ruby("躓く"));
        assertEquals("[0-1 ゆう, 1-2 ずう]", ruby("融通"));

        ArrayList<JapaneseReading.FuriganaSegment> provider = new ArrayList<>();
        provider.add(new JapaneseReading.FuriganaSegment(0, 1, "つづ"));
        JapaneseReading provided =
                SpicyJapaneseChineseProcessor.analyzeJapaneseLineWithProviderFurigana("続く", provider);
        assertEquals("accepted", provided.readingContext.providerEvidence.get(0).status);
    }

    @Test
    public void djiDigraphsProjectAsOneMora() {
        assertEquals("ja", analyze("ぢゃ").romaji);
    }

    @Test
    public void ichiBeforeTheDigitKyuuDoesNotGeminate() {
        SpicyJapaneseChineseProcessor.JapaneseDebugSnapshot year =
                SpicyJapaneseChineseProcessor.debugJapaneseSnapshot("一九", null);
        assertFalse(year.tokens.stream().anyMatch(
                token -> "ja.reading.phonetic.ichi-k-row".equals(token.ruleId)));
        assertEquals("いち", year.tokens.get(0).selectedReading);
        assertEquals("ikkai", analyze("一回").romaji);
    }

    private static JapaneseReading analyze(String text) {
        JapaneseReading reading = SpicyJapaneseChineseProcessor.analyzeJapaneseLine(text, null);
        assertNotNull(text, reading);
        return reading;
    }

    private static void assertReading(String text, String romaji, String firstTokenKana) {
        assertEquals(text, romaji, analyze(text).romaji);
        assertEquals(text, firstTokenKana, SpicyJapaneseChineseProcessor
                .debugJapaneseSnapshot(text, null).tokens.get(0).selectedReading);
    }

    private static String ruby(String text) {
        List<String> out = new ArrayList<>();
        for (JapaneseReading.FuriganaSegment f : analyze(text).furigana) {
            out.add(f.start + "-" + f.end + " " + f.reading);
        }
        return out.toString();
    }
}
