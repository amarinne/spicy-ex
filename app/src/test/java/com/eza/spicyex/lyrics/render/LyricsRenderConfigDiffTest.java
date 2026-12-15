package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.Settings;
import com.eza.spicyex.lyrics.ai.TranslationConfig;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.testsupport.FakeAndroidContext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.settings.values.LyricsFont;
import com.eza.spicyex.settings.values.WordBounceMode;

import java.lang.reflect.Field;
import org.junit.Test;

/**
 * F11: now-playing reuses this shared difference calculation instead of a hand-rolled field
 * comparison. These cases pin the fields the hand-rolled version missed: a custom card size
 * change, Apple motion/blur settings, and the bounce scope must all invalidate.
 */
public class LyricsRenderConfigDiffTest {
    private LyricsRenderConfig base() {
        return LyricsRenderConfig.read(null, null);
    }

    private static Object fieldValue(LyricsRenderConfig config, String field) throws Exception {
        Field target = LyricsRenderConfig.class.getDeclaredField(field);
        target.setAccessible(true);
        return target.get(config);
    }

    private static LyricsRenderConfig withField(String field, Object value) throws Exception {
        LyricsRenderConfig config = LyricsRenderConfig.read(null, null);
        Field target = LyricsRenderConfig.class.getDeclaredField(field);
        target.setAccessible(true);
        if (target.getType() == boolean.class) {
            target.setBoolean(config, (Boolean) value);
        } else if (target.getType() == float.class) {
            target.setFloat(config, ((Number) value).floatValue());
        } else {
            target.set(config, value);
        }
        return config;
    }

    @Test
    public void identicalConfigsHaveNoChanges() {
        assertFalse(base().diff(base()).hasChanges);
    }

    @Test
    public void translationFieldsAreTheHolderValues() {
        TranslationConfig translation = TranslationConfig.read(null);
        LyricsRenderConfig config = base();
        assertEquals(translation.enabled, config.translationEnabled);
        assertEquals(translation.backend.storedLabel(), config.translationBackend);
        assertEquals(translation.target, config.translationTarget);
        assertEquals(translation.identityInputs().configId(),
                config.translation.identityInputs().configId());
    }

    @Test
    public void customFontPathInvalidatesBothSurfacesWithoutChangingFontMode() throws Exception {
        LyricsRenderConfig previous = withField("lyricsFont", LyricsFont.CUSTOM);
        LyricsRenderConfig next = withField("lyricsFont", LyricsFont.CUSTOM);
        Field path = LyricsRenderConfig.class.getDeclaredField("lyricsFontCustomPath");
        path.setAccessible(true);
        path.set(previous, "/fonts/first.ttf");
        path.set(next, "/fonts/second.ttf");

        LyricsRenderConfig.Diff diff = previous.diff(next);
        assertTrue(diff.needsRowRemount);
        assertTrue(diff.liveCardConfigChanged);
        assertTrue(diff.hasChanges);
    }

    @Test
    public void customCardSizeInvalidatesLiveCard() throws Exception {
        float current = (Float) fieldValue(base(), "liveCardTextSizeMultiplier");
        LyricsRenderConfig.Diff diff = base().diff(
                withField("liveCardTextSizeMultiplier", current + 1.0f));
        assertTrue(diff.liveCardConfigChanged);
        assertTrue(diff.hasChanges);
    }

    @Test
    public void appleMotionFlagsInvalidate() throws Exception {
        boolean current = (Boolean) fieldValue(base(), "appleLift");
        LyricsRenderConfig.Diff diff = base().diff(withField("appleLift", !current));
        assertTrue(diff.needsToggleOnly);
        assertTrue(diff.hasChanges);
    }

    /** Spotlight asks for word spans itself, so entering it changes the row shape. */
    @Test
    public void switchingSpotlightRebuildsRows() throws Exception {
        LyricsRenderConfig.Diff diff = base().diff(withField("spotlight", true));
        assertTrue(diff.needsRowRemount);
        assertTrue(diff.hasChanges);
    }

    @Test
    public void bounceScopeInvalidates() throws Exception {
        WordBounceMode current = (WordBounceMode) fieldValue(base(), "wordBounceScope");
        LyricsRenderConfig.Diff diff = base().diff(withField("wordBounceScope",
                current == WordBounceMode.ALL_SYNCED_ROWS
                        ? WordBounceMode.SYNCED_WORDS_ONLY : WordBounceMode.ALL_SYNCED_ROWS));
        assertTrue(diff.needsToggleOnly);
        assertTrue(diff.hasChanges);
    }

    @Test
    public void blurControlsInvalidate() throws Exception {
        boolean current = (Boolean) fieldValue(base(), "lineBlurEnabled");
        LyricsRenderConfig.Diff diff = base().diff(withField("lineBlurEnabled", !current));
        assertTrue(diff.needsToggleOnly);
        assertTrue(diff.hasChanges);
    }

    @Test
    public void cardConfigKeyCoversTheCustomSizeMultiplier() throws Exception {
        LyricsRenderConfig base = LyricsRenderConfig.read(null, null);
        float current = base.liveCardTextSizeMultiplier;
        LyricsRenderConfig changed = withField("liveCardTextSizeMultiplier", current + 1.0f);
        // F11: the card remounts only when its key moves. A multiplier change that leaves
        // the key still would never rebuild the mounted row.
        assertTrue(!LiveLyricCardView.configKey(base).equals(
                LiveLyricCardView.configKey(changed)));
    }

    @Test
    public void japaneseCycleModeHonorsLastCycleModeInReadAndDiff() {
        FakeAndroidContext context = new FakeAndroidContext();
        SettingsStore store = new SettingsStore(context);
        store.put(Settings.JAPANESE_READING_MODE, "cycle");
        store.put(Settings.LAST_JAPANESE_CYCLE_MODE, SpotifyPlusConfig.JP_READING_FURIGANA_ONLY);

        SpotifyPlusConfig config = SpotifyPlusConfig.from(context);
        LyricsRenderConfig first = LyricsRenderConfig.read(context, config);
        assertEquals(SpotifyPlusConfig.JP_READING_FURIGANA_ONLY, first.defaultJapaneseReadingMode);

        store.put(Settings.LAST_JAPANESE_CYCLE_MODE, SpotifyPlusConfig.JP_READING_FURIGANA_ROMAJI);
        LyricsRenderConfig second = LyricsRenderConfig.read(context, config);
        assertEquals(SpotifyPlusConfig.JP_READING_FURIGANA_ROMAJI, second.defaultJapaneseReadingMode);

        LyricsRenderConfig.Diff diff = first.diff(second);
        assertTrue(diff.japaneseModeConfigChanged);
        assertTrue(diff.needsRowRemount);
        assertTrue(diff.hasChanges);
    }
}
