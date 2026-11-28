package com.eza.spicyex.lyrics;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.settings.values.SecondaryTextMode;
import com.eza.spicyex.settings.values.TextSizeMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LyricsShellSettingsTest {
    private static final class OrientedContext extends ContextWrapper {
        final FakeAndroidContext fake;
        final Configuration configuration = new Configuration();
        final Context appContext;
        final Resources resources = new Resources(null, null, null) {
            @Override public Configuration getConfiguration() {
                return configuration;
            }
        };

        OrientedContext() {
            this(new FakeAndroidContext(), null);
        }

        OrientedContext(FakeAndroidContext sharedFake, Context appContext) {
            super(null);
            this.fake = sharedFake;
            this.appContext = appContext;
        }

        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return fake.getSharedPreferences(name, mode);
        }

        @Override public Resources getResources() {
            return resources;
        }

        @Override public Context getApplicationContext() {
            return appContext != null ? appContext : this;
        }
    }

    @Test
    public void fullscreenControlsTimeoutReadsLiveUpdatesAndLegacyAlwaysOn() {
        FakeAndroidContext context = new FakeAndroidContext();
        SharedPreferences prefs = context.getSharedPreferences(SpotifyPlusConfig.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(Settings.FULLSCREEN_CONTROLS.key, "Always on").apply();

        SpotifyPlusConfig config = SpotifyPlusConfig.from(context);
        LyricsShellSettings shell = new LyricsShellSettings(context, config);
        assertEquals(0, shell.fullscreenControlsTimeoutSeconds());

        new SettingsStore(context).put(Settings.FULLSCREEN_CONTROLS, "17 seconds");
        assertEquals(17, shell.fullscreenControlsTimeoutSeconds());
    }

    @Test
    public void liveCardSecondaryModeFallsBackToLegacyTransliterationToggle() {
        FakeAndroidContext context = new FakeAndroidContext();
        SharedPreferences prefs = context.getSharedPreferences(SpotifyPlusConfig.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(Settings.LIVE_CARD_SHOW_TRANSLITERATION.key, true).apply();

        LyricsShellSettings shell = new LyricsShellSettings(context, null);
        assertEquals(SecondaryTextMode.TRANSLITERATION, shell.liveCardSecondaryMode());
        assertTrue(shell.liveCardShowTransliteration());
        assertFalse(shell.liveCardShowTranslation());

        new SettingsStore(context).put(Settings.LIVE_CARD_SECONDARY_MODE, SecondaryTextMode.TRANSLATION.storedLabel());
        assertEquals(SecondaryTextMode.TRANSLATION, shell.liveCardSecondaryMode());
        assertFalse(shell.liveCardShowTransliteration());
        assertTrue(shell.liveCardShowTranslation());
    }

    @Test
    public void landscapeInheritsScaledPortraitSizeUntilLandscapeOverrideExists() {
        OrientedContext context = new OrientedContext();
        context.configuration.orientation = Configuration.ORIENTATION_PORTRAIT;
        SettingsStore store = new SettingsStore(context);
        SpotifyPlusConfig config = SpotifyPlusConfig.from(context);
        LyricsShellSettings shell = new LyricsShellSettings(context, config);

        store.put(Settings.LYRICS_TEXT_SIZE, TextSizeMode.LARGE.storedLabel());
        float portraitSize = TextSizeMode.LARGE.multiplier();
        assertEquals(portraitSize, shell.lyricsTextSizeMultiplier(), 0.0001f);

        context.configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        assertEquals(portraitSize * LyricsShellSettings.LANDSCAPE_FIT_SCALE,
                shell.lyricsTextSizeMultiplier(), 0.0001f);

        store.put(Settings.LYRICS_TEXT_SIZE, TextSizeMode.LARGE.storedLabel());
        assertEquals(portraitSize, shell.lyricsTextSizeMultiplier(), 0.0001f);
    }

    @Test
    public void activityOrientationWinsOverProcessOrientationForPortraitSizeInheritance() {
        FakeAndroidContext sharedPrefsHost = new FakeAndroidContext();
        OrientedContext processContext = new OrientedContext(sharedPrefsHost, null);
        OrientedContext activityContext = new OrientedContext(sharedPrefsHost, processContext);

        // Process is landscape while Activity window is portrait (for example split-screen/freeform).
        processContext.configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        activityContext.configuration.orientation = Configuration.ORIENTATION_PORTRAIT;

        SettingsStore activityStore = new SettingsStore(activityContext);
        SpotifyPlusConfig config = SpotifyPlusConfig.from(activityContext);
        LyricsShellSettings shell = new LyricsShellSettings(activityContext, config);

        activityStore.put(Settings.LYRICS_TEXT_SIZE, TextSizeMode.LARGE.storedLabel());
        assertFalse(activityStore.inheritsPortraitValue(Settings.LYRICS_TEXT_SIZE));
        assertTrue(config.inheritsPortraitValue(Settings.LYRICS_TEXT_SIZE));
        assertFalse(config.inheritsPortraitValue(activityContext, Settings.LYRICS_TEXT_SIZE));
        assertEquals(TextSizeMode.LARGE.multiplier(), shell.lyricsTextSizeMultiplier(), 0.0001f);

        // Flip: Activity window is landscape while process is portrait.
        processContext.configuration.orientation = Configuration.ORIENTATION_PORTRAIT;
        activityContext.configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;

        assertTrue(activityStore.inheritsPortraitValue(Settings.LYRICS_TEXT_SIZE));
        assertFalse(config.inheritsPortraitValue(Settings.LYRICS_TEXT_SIZE));
        assertTrue(config.inheritsPortraitValue(activityContext, Settings.LYRICS_TEXT_SIZE));
        assertEquals(TextSizeMode.LARGE.multiplier() * LyricsShellSettings.LANDSCAPE_FIT_SCALE,
                shell.lyricsTextSizeMultiplier(), 0.0001f);

        // Once landscape writes its own override via Activity store, inheritance stops.
        activityStore.put(Settings.LYRICS_TEXT_SIZE, TextSizeMode.LARGE.storedLabel());
        assertFalse(activityStore.inheritsPortraitValue(Settings.LYRICS_TEXT_SIZE));
        assertFalse(config.inheritsPortraitValue(activityContext, Settings.LYRICS_TEXT_SIZE));
        assertEquals(TextSizeMode.LARGE.multiplier(), shell.lyricsTextSizeMultiplier(), 0.0001f);
    }

    @Test
    public void cycleModesReadLiveConfigWrites() {
        FakeAndroidContext context = new FakeAndroidContext();
        SettingsStore store = new SettingsStore(context);
        LyricsShellSettings shell = new LyricsShellSettings(context, SpotifyPlusConfig.from(context));

        store.put(Settings.LAST_CHINESE_CYCLE_MODE, "jyutping");
        store.put(Settings.LAST_KOREAN_CYCLE_MODE, KoreanDisplayMode.VN_PRONUNCIATION.value);
        store.put(Settings.LAST_CYRILLIC_CYCLE_MODE, "Ukrainian");

        assertEquals("jyutping", shell.defaultChineseMode("cycle"));
        assertEquals(KoreanDisplayMode.VN_PRONUNCIATION.value, shell.currentKoreanMode("cycle"));
        assertEquals("Ukrainian", shell.currentCyrillicMode("cycle"));
    }

    @Test
    public void nullContextAndConfigReturnSafeDefaults() {
        LyricsShellSettings shell = new LyricsShellSettings(null, null);
        assertFalse(shell.attachTransliterationToWordsEnabled());
        assertEquals(TextSizeMode.DEFAULT, shell.lyricsTextSizeMode());
        assertEquals(TextSizeMode.DEFAULT, shell.liveCardTextSizeMode());
        assertEquals(SecondaryTextMode.MAIN_ONLY, shell.liveCardSecondaryMode());
    }
}
