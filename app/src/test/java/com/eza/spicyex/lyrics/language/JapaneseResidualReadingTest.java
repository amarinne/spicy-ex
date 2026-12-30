package com.eza.spicyex.lyrics.language;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.eza.spicyex.lyrics.reading.JapaneseReading;
import com.eza.spicyex.lyrics.reading.JapaneseReadingPolicyModels;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** Mirrors residual-readings.test.ts and linguistic-regressions.test.ts in japanese-lyrics-processor. */
public class JapaneseResidualReadingTest {
    @Test
    public void overlappingSokuonPairsAllGeminate() {
        assertRomaji("買っちゃって", "kacchatte");
        assertRomaji("なっちゃった", "nacchatta");
        assertEquals(Collections.emptyList(), analyze("買っちゃって").diagnostics);
    }

    @Test
    public void sokuonNeverDoublesALatinLetter() {
        assertRomaji("あっbaby", "a baby");
    }

    @Test
    public void historicalKanaAndIterationMarksDoNotLeakIntoRomaji() {
        assertRomaji("こゝろ", "kokoro");
        assertRomaji("いすゞ", "isuzu");
        assertRomaji("つゞく", "tsuzuku");
        assertRomaji("少しづゝ", "sukoshi zutsu");
        assertRomaji("ゐる", "iru");
    }

    @Test
    public void rubyAnchorsOnOkuriganaSpelledUnlikeItSoundsAndCoversShime() {
        assertEquals("[0-1 ある]", ruby(analyze("或いは")));
        assertEquals("[0-2 しめきり]", ruby(analyze("〆切")));
    }

    @Test
    public void particleFusedIntoAKanaWordSoundsLikeTheStandaloneParticle() {
        assertRomaji("こんにちは", "konnichiwa");
        assertRomaji("こんばんは", "konbanwa");
        assertRomaji("あるいは", "aruiwa");
        assertRomaji("もしくは", "moshikuwa");
        assertRomaji("ははは", "hahaha");
        assertRomaji("へや", "heya");
    }

    @Test
    public void heldLongMarkSplitOffByTheTokenizerExtendsThePreviousVowel() {
        assertRomaji("好きー", "sukii");
        assertRomaji("愛してるー", "aishiteruu");
        assertRomaji("君がー", "kimi gaa");
        assertRomaji("僕はー", "boku waa");
        assertRomaji("好きーー", "sukiii");
        assertRomaji("好きーだよ", "sukii da yo");
        assertRomaji("好き ー", "suki");
    }

    @Test
    public void foreignKatakanaPairsContractToOneMora() {
        assertRomaji("デュエット", "dyuetto");
        assertRomaji("プロデューサー", "purodyuusaa");
        assertRomaji("フュージョン", "fyuujon");
        assertRomaji("インタヴュー", "intavyuu");
        assertRomaji("イェーイ", "yeei");
        assertRomaji("クォーター", "kwootaa");
        assertRomaji("フユ", "fuyu");
    }

    @Test
    public void readingRulesSeeThroughInferredSoftWhitespace() {
        assertEquals("itte", soft("言っ て", 3).romaji);
        assertEquals("yo ji", soft("四 時", 2).romaji);
        JapaneseReading step = soft("一 歩", 2);
        assertEquals("ippo", step.romaji);
        assertEquals("[0-1 いっ, 2-3 ぽ]", ruby(step));
        assertEquals("kowareta yo kono sekai de", soft("壊れたよ この世界で", 5).romaji);
        // Authored whitespace stays a hard phrase boundary.
        assertRomaji("言っ て", "i te");
    }

    @Test
    public void silentTokenKeepsTheSeparatorInFrontOfIt() {
        assertRomaji("九っが", "kyuugga");
        assertRomaji("九 っが", "kyuu gga");
    }

    @Test
    public void runsOfNonBmpCharactersDoNotSwallowTheTextAfterThem() {
        assertRomaji("🎵🎵好き🎵🎵", "🎵🎵suki🎵🎵");
        assertRomaji("🌸🌸🌸明日、🌸🌸", "🌸🌸🌸ashita、🌸🌸");
        assertRomaji("(𠮷𠮷)と", "(𠮷𠮷)to");
    }

    private static JapaneseReading analyze(String text) {
        JapaneseReading reading = SpicyJapaneseChineseProcessor.analyzeJapaneseLine(text, null);
        assertNotNull(text, reading);
        return reading;
    }

    private static JapaneseReading soft(String text, int offset) {
        return SpicyJapaneseChineseProcessor.analyzeJapaneseLine(text, null, Arrays.asList(
                new JapaneseReadingPolicyModels.BoundaryEvidence(offset, "inferred-soft", "soft", null)));
    }

    private static void assertRomaji(String text, String romaji) {
        assertEquals(text, romaji, analyze(text).romaji);
    }

    private static String ruby(JapaneseReading reading) {
        List<String> out = new ArrayList<>();
        for (JapaneseReading.FuriganaSegment f : reading.furigana) {
            out.add(f.start + "-" + f.end + " " + f.reading);
        }
        return out.toString();
    }
}
