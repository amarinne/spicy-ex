package com.eza.spicyex.hooks;

import com.eza.spicyex.lyrics.DetectionResult;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ScriptClassifier;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeSpicyShellParityTest {
    @Test
    public void chineseChipGlyphRecognizesJyutpingAndEzaVariants() {
        assertEquals("粤", NativeSpicyShellView.chineseChipGlyph("jyutping"));
        assertEquals("粤", NativeSpicyShellView.chineseChipGlyph("jyutping-eza"));
        assertEquals("粤", NativeSpicyShellView.chineseChipGlyph("cantonese-eza"));
        assertEquals("拼", NativeSpicyShellView.chineseChipGlyph("pinyin"));
        assertEquals("拼", NativeSpicyShellView.chineseChipGlyph("pinyin-eza"));
        assertEquals("拼", NativeSpicyShellView.chineseChipGlyph("auto-eza"));
    }

    @Test
    public void translationCandidateHonorsConfiguredNonEnglishTarget() {
        LyricsDocument englishDoc = doc("en", "Never gonna give you up", null);
        assertFalse(NativeSpicyShellView.hasTranslationCandidate(englishDoc, "en"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(englishDoc, "vi"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(englishDoc, "ja"));

        LyricsDocument japaneseDoc = doc("ja", "夜に駆ける", null);
        assertFalse(NativeSpicyShellView.hasTranslationCandidate(japaneseDoc, "ja"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(japaneseDoc, "vi"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(japaneseDoc, "en"));

        String viText = "Chạy ngay đi trước khi mọi điều dần tồi tệ hơn";
        DetectionResult viDetected = DetectionResult.detected(
                "r0", viText, ScriptClassifier.ScriptClass.LATIN, "vi", 0.99);
        LyricsDocument vietnameseDoc = doc("vi", viText, viDetected);
        assertFalse(NativeSpicyShellView.hasTranslationCandidate(vietnameseDoc, "vi"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(vietnameseDoc, "en"));
        assertTrue(NativeSpicyShellView.hasTranslationCandidate(vietnameseDoc, "ja"));
    }

    private static LyricsDocument doc(String language, String text, DetectionResult detection) {
        LyricsDocument doc = new LyricsDocument();
        doc.language = language;
        LyricsLine line = new LyricsLine();
        line.text = text;
        line.detection = detection;
        doc.lines.add(line);
        return doc;
    }
}
