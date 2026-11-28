package com.eza.spicyex.lyrics.processing;

import com.eza.spicyex.lyrics.language.LyricsLocalRomanizer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;

public class SpicyProcessingTest {
    @Test
    public void thaiNeedsPreliminaryRomanizationWork() {
        assertTrue(SpicyProcessing.hasRomanizationWorkQuick("ฉันรักเธอ"));

        LyricsLine line = new LyricsLine();
        line.text = "ฉันรักเธอ";
        assertTrue(LyricsLocalRomanizer.shouldGoogleRomanize(true, line));
        assertFalse(LyricsLocalRomanizer.shouldGoogleRomanize(false, line));
    }

    @Test
    public void mapsIndicIso3LanguagesToIso2() {
        assertEquals("hi", com.eza.spicyex.lyrics.LyricUtils.toIso2("hin"));
        assertEquals("pa", com.eza.spicyex.lyrics.LyricUtils.toIso2("pan"));
        assertEquals("pa", com.eza.spicyex.lyrics.LyricUtils.toIso2("pun"));
        assertEquals("bn", com.eza.spicyex.lyrics.LyricUtils.toIso2("ben"));
        assertEquals("mr", com.eza.spicyex.lyrics.LyricUtils.toIso2("mar"));
        assertEquals("ta", com.eza.spicyex.lyrics.LyricUtils.toIso2("tam"));
        assertEquals("te", com.eza.spicyex.lyrics.LyricUtils.toIso2("tel"));
        assertEquals("ur", com.eza.spicyex.lyrics.LyricUtils.toIso2("urd"));
        assertEquals("gu", com.eza.spicyex.lyrics.LyricUtils.toIso2("guj"));
        assertEquals("kn", com.eza.spicyex.lyrics.LyricUtils.toIso2("kan"));
        assertEquals("ml", com.eza.spicyex.lyrics.LyricUtils.toIso2("mal"));
    }

    @Test
    public void indicScriptsTriggerEnglishTranslationWork() {
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("तुम ही हो", "en"));
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("ਸਾਡਾ ਪਿਆਰ", "en"));
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("ভালোবাসা", "en"));
        assertTrue(SpicyProcessing.shouldTranslateLine("तुम ही हो", "hin", "en"));
        assertTrue(SpicyProcessing.shouldTranslateLine("ਸਾਡਾ ਪਿਆਰ", "pan", "en"));
        assertTrue(SpicyProcessing.shouldTranslateLine("ভালোবাসা", "ben", "en"));
    }

    @Test
    public void indicSourceHintTriggersTranslationForLatinLyrics() {
        assertTrue(SpicyProcessing.flagsFor("tum hi ho ab tum hi ho", "hin", "en").translationPending);
        assertTrue(SpicyProcessing.shouldTranslateLine("sada pyaar", "pan", "en"));
    }

    @Test
    public void latinLyricsTriggerAutoEnglishTranslationWork() {
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("Na de dil pardesi nu", "en"));
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("tainu nit da rona pai jaauga", "en"));
        assertFalse(SpicyProcessing.hasTranslationWorkQuick("I know this song is already English", "en"));
    }

    @Test
    public void knownEnglishLyricsSkipEnglishTranslationButTranslateToOtherTargets() {
        assertFalse(SpicyProcessing.flagsFor("I know this song is already English", "eng", "en").translationPending);
        assertFalse(SpicyProcessing.flagsFor("I know this song is already English", "en", "en").translationPending);
        assertFalse(SpicyProcessing.flagsFor("I know this song is already English", "en-US", "en").translationPending);
        assertFalse(SpicyProcessing.flagsFor("I know this song is already English", "English", "en").translationPending);
        assertTrue(SpicyProcessing.flagsFor("I know this song is already English", "eng", "zh").translationPending);
    }

    @Test
    public void documentGateSkipsClearlyEnglishAutoSource() {
        LyricsDocument english = new LyricsDocument();
        LyricsLine englishLine = new LyricsLine();
        englishLine.text = "I know this song is already English and it is for you";
        english.lines.add(englishLine);
        assertFalse(LyricsDocumentProcessor.hasGeneratedTranslationWork(english, "unknown", "en"));

        LyricsDocument punjabi = new LyricsDocument();
        LyricsLine punjabiLine = new LyricsLine();
        punjabiLine.text = "tainu nit da rona pai jaauga na de dil pardesi nu";
        punjabi.lines.add(punjabiLine);
        assertTrue(LyricsDocumentProcessor.hasGeneratedTranslationWork(punjabi, "unknown", "en"));
    }

    @Test
    public void realCachedIndicLyricLinesTriggerEnglishTranslationWork() {
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("ओ सनम, ओ जिगर, तुमको हो क्या ही खबर", "en"));
        assertTrue(SpicyProcessing.hasTranslationWorkQuick("ਕੋਈ ਜੰਮਿਆ ਆਸ਼ਿਕ਼ ਨੀ ਇੱਥੇ ਜਿੱਤਣ ਲਈ", "en"));
    }

    @Test
    public void autoModeUsesGoogleAutoSource() {
        assertEquals("auto", LyricsSecondaryProcessingSession.effectiveGoogleSourceLanguage("auto", "hi"));
        assertEquals("auto", LyricsSecondaryProcessingSession.effectiveGoogleSourceLanguage("", "ja"));
        assertEquals("hin", LyricsSecondaryProcessingSession.effectiveGoogleSourceLanguage("manual", "hin"));
    }

    @Test
    public void indicScriptsDoNotTriggerWhenTargetMatchesScriptLanguage() {
        assertFalse(SpicyProcessing.shouldTranslateLine("तुम ही हो", "hin", "hi"));
        assertFalse(SpicyProcessing.shouldTranslateLine("ਸਾਡਾ ਪਿਆਰ", "pan", "pa"));
        assertFalse(SpicyProcessing.shouldTranslateLine("ভালোবাসা", "ben", "bn"));
    }
}
