package com.eza.spicyex.lyrics.cache;

import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.google.gson.JsonObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ProcessedLyricsCacheChineseModeTest {
    @Test
    public void normalizeChineseModePreservesEzaSuffix() {
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_PINYIN + "-eza",
                ProcessedLyricsCache.normalizeChineseMode("pinyin-eza"));
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_JYUTPING + "-eza",
                ProcessedLyricsCache.normalizeChineseMode("jyutping-eza"));
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_JYUTPING + "-eza",
                ProcessedLyricsCache.normalizeChineseMode("cantonese-eza"));
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_PINYIN + "-eza",
                ProcessedLyricsCache.normalizeChineseMode("auto-eza"));
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_JYUTPING,
                ProcessedLyricsCache.normalizeChineseMode("jyutping"));
        assertEquals(SpotifyPlusConfig.CHINESE_MODE_PINYIN,
                ProcessedLyricsCache.normalizeChineseMode("pinyin"));
    }

    @Test
    public void saveAndApplySoundRecordPreservesEzaChineseModes() {
        LyricsDocument source = new LyricsDocument();
        LyricsLine canto = new LyricsLine();
        canto.text = "海闊天空";
        canto.romanizedText = "hỏi phut thiên hung";
        canto.chineseMode = "jyutping-eza";
        source.lines.add(canto);

        LyricsLine mando = new LyricsLine();
        mando.text = "你好世界";
        mando.romanizedText = "nỉ hảo sư chiê";
        mando.chineseMode = "pinyin-eza";
        source.lines.add(mando);

        CanonicalBase base = CanonicalBase.fromDocument("track-eza", source);
        JsonObject record = ProcessedLyricsCache.buildSoundRecord(source, base, "sound-eza", true);
        assertNotNull(record);

        LyricsDocument restored = new LyricsDocument();
        for (LyricsLine line : source.lines) {
            LyricsLine copy = new LyricsLine();
            copy.text = line.text;
            restored.lines.add(copy);
        }

        ProcessedLyricsCache.Applied applied =
                ProcessedLyricsCache.applySoundRecord(restored, base, record);
        assertTrue(applied.present);
        assertTrue(applied.complete);
        assertEquals(2, applied.rows);
        assertEquals("jyutping-eza", restored.lines.get(0).chineseMode);
        assertEquals("pinyin-eza", restored.lines.get(1).chineseMode);
    }
}
