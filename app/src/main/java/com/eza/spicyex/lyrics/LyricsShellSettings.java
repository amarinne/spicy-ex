package com.eza.spicyex.lyrics;

import android.content.Context;

import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.AnimationStyle;
import com.eza.spicyex.settings.values.BackgroundQuality;
import com.eza.spicyex.settings.values.ChineseMode;
import com.eza.spicyex.settings.values.CyrillicMode;
import com.eza.spicyex.settings.values.FullscreenControlsTimeout;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.settings.values.LineSpacingMode;
import com.eza.spicyex.settings.values.LineSyncFill;
import com.eza.spicyex.settings.values.LiveCardAnimation;
import com.eza.spicyex.settings.values.LiveCardGlow;
import com.eza.spicyex.settings.values.LiveCardOverflow;
import com.eza.spicyex.settings.values.LiveCardScrollScope;
import com.eza.spicyex.settings.values.LiveCardTransition;
import com.eza.spicyex.settings.values.SecondaryTextMode;
import com.eza.spicyex.settings.values.StoredValues;
import com.eza.spicyex.settings.values.TextSizeMode;
import com.eza.spicyex.settings.values.TextWeight;

import static com.eza.spicyex.lyrics.LyricUtils.safe;

/**
 * Owns normalized runtime reads for the fullscreen and now-playing lyrics surfaces.
 * Does not own schema/default declaration (Settings) or panel writes (SettingsStore).
 * Reads exclusively through live {@link SpotifyPlusConfig}.
 */
public final class LyricsShellSettings {
    /**
     * A landscape screen is about half as tall, so a size chosen in portrait shows only two or
     * three lines there. Until the user sets a landscape size of their own (see
     * Settings#landscapeKey), landscape uses the portrait choice scaled to fit instead.
     */
    public static final float LANDSCAPE_FIT_SCALE = 0.78f;

    private final Context context;
    private final SpotifyPlusConfig config;

    /** Scales the lyrics (and with them the secondary lines) on surfaces that are laid out large
     *  and shown small, such as the landscape picture-in-picture window. */
    private float textBoost = 1f;

    public LyricsShellSettings(Context context, SpotifyPlusConfig config) {
        this.context = context;
        this.config = config != null
                ? config
                : (context == null ? null : SpotifyPlusConfig.from(context));
    }

    public boolean attachTransliterationToWordsEnabled() {
        return config != null && config.get(Settings.ALIGNED_PER_WORD_ROMAJI);
    }

    /** 0 means the controls remain visible; otherwise the whole-second hide delay. */
    public int fullscreenControlsTimeoutSeconds() {
        String value = config == null
                ? Settings.FULLSCREEN_CONTROLS.defaultValue
                : config.get(Settings.FULLSCREEN_CONTROLS);
        return FullscreenControlsTimeout.parseSeconds(value);
    }

    public LineSpacingMode lineSpacingMode() {
        return config == null
                ? LineSpacingMode.MORE
                : config.get(Settings.LINE_SPACING, LineSpacingMode.class);
    }

    public float lineSpacingMultiplier() {
        LineSpacingMode spacing = lineSpacingMode();
        if (spacing == LineSpacingMode.CUSTOM) {
            int hundredths = config == null
                    ? Settings.LINE_SPACING_CUSTOM.defaultValue
                    : config.get(Settings.LINE_SPACING_CUSTOM);
            return Math.max(0f, Math.min(5f, hundredths / 100f));
        }
        // Widened spread so the setting is clearly visible (previously 0.82–1.45 barely moved the
        // ~10/13dp row padding it scales). Tune freely.
        // Dialed back from the old 0.7–4.2 spread (too coarse a jump per step) to finer increments.
        switch (spacing) {
            case COMPACT: return 0.8f;
            case SPACIOUS: return 1.5f;
            case MORE: return 2.0f;
            case MAX: return 2.5f;
            default: return 1.1f;
        }
    }

    public TextWeight lyricWeight() {
        return readWeight(Settings.LYRICS_WEIGHT);
    }

    public TextWeight liveCardWeight() {
        return readWeight(Settings.LIVE_CARD_WEIGHT);
    }

    private TextWeight readWeight(Settings.Setting<String> setting) {
        return config == null
                ? StoredValues.defaultValue(TextWeight.class)
                : config.get(setting, TextWeight.class);
    }

    public TextSizeMode lyricsTextSizeMode() {
        return config == null
                ? StoredValues.defaultValue(TextSizeMode.class)
                : config.get(Settings.LYRICS_TEXT_SIZE, TextSizeMode.class);
    }

    public LyricsShellSettings withTextBoost(float boost) {
        textBoost = boost;
        return this;
    }

    public float lyricsTextSizeMultiplier() {
        return rawLyricsTextSizeMultiplier() * textBoost;
    }

    private float rawLyricsTextSizeMultiplier() {
        float base;
        if (lyricsTextSizeMode() == TextSizeMode.CUSTOM) {
            int hundredths = config == null
                    ? Settings.LYRICS_TEXT_SIZE_CUSTOM.defaultValue
                    : config.get(Settings.LYRICS_TEXT_SIZE_CUSTOM);
            base = Math.max(0f, Math.min(5f, hundredths / 100f));
        } else {
            base = lyricsTextSizeMode().multiplier();
        }
        return inheritsPortraitSize() ? base * LANDSCAPE_FIT_SCALE : base;
    }

    private boolean inheritsPortraitSize() {
        return config != null && context != null
                && config.inheritsPortraitValue(context, Settings.LYRICS_TEXT_SIZE);
    }

    public boolean adaptiveTextSizeEnabled() {
        return config == null
                ? Settings.LYRICS_ADAPTIVE_TEXT_SIZE.defaultValue
                : config.get(Settings.LYRICS_ADAPTIVE_TEXT_SIZE);
    }

    /** Independent size mode for the now-playing live card (Settings.LIVE_CARD_TEXT_SIZE). */
    public TextSizeMode liveCardTextSizeMode() {
        return config == null
                ? StoredValues.defaultValue(TextSizeMode.class)
                : config.get(Settings.LIVE_CARD_TEXT_SIZE, TextSizeMode.class);
    }

    public float liveCardTextSizeMultiplier() {
        if (liveCardTextSizeMode() == TextSizeMode.CUSTOM) {
            int hundredths = config == null
                    ? Settings.LIVE_CARD_TEXT_SIZE_CUSTOM.defaultValue
                    : config.get(Settings.LIVE_CARD_TEXT_SIZE_CUSTOM);
            return Math.max(0f, Math.min(5f, hundredths / 100f));
        }
        return liveCardTextSizeMode().multiplier();
    }

    public SecondaryTextMode liveCardSecondaryMode() {
        if (config == null) {
            return StoredValues.fromStored(
                    SecondaryTextMode.class, Settings.LIVE_CARD_SECONDARY_MODE.defaultValue);
        }
        if (config.contains(Settings.LIVE_CARD_SECONDARY_MODE)) {
            return config.get(Settings.LIVE_CARD_SECONDARY_MODE, SecondaryTextMode.class);
        }
        if (config.contains(Settings.LIVE_CARD_SHOW_TRANSLITERATION)
                && config.get(Settings.LIVE_CARD_SHOW_TRANSLITERATION)) {
            return SecondaryTextMode.TRANSLITERATION;
        }
        return StoredValues.fromStored(
                SecondaryTextMode.class, Settings.LIVE_CARD_SECONDARY_MODE.defaultValue);
    }

    public boolean liveCardShowTransliteration() {
        return liveCardSecondaryMode().showsTransliteration();
    }

    public boolean liveCardShowTranslation() {
        return liveCardSecondaryMode().showsTranslation();
    }

    public LiveCardAnimation liveCardAnimationMode() {
        return config == null
                ? StoredValues.defaultValue(LiveCardAnimation.class)
                : config.get(Settings.LIVE_CARD_ANIMATION, LiveCardAnimation.class);
    }

    public LiveCardGlow liveCardGlowMode() {
        return config == null
                ? StoredValues.defaultValue(LiveCardGlow.class)
                : config.get(Settings.LIVE_CARD_GLOW, LiveCardGlow.class);
    }

    public LineSyncFill liveCardLineSyncFillMode() {
        return config == null
                ? StoredValues.defaultValue(LineSyncFill.class)
                : config.get(Settings.LIVE_CARD_LINE_SYNC_FILL, LineSyncFill.class);
    }

    public LiveCardTransition liveCardTransitionMode() {
        return config == null
                ? StoredValues.defaultValue(LiveCardTransition.class)
                : config.get(Settings.LIVE_CARD_TRANSITION, LiveCardTransition.class);
    }

    public LiveCardOverflow liveCardOverflowMode() {
        return config == null
                ? StoredValues.defaultValue(LiveCardOverflow.class)
                : config.get(Settings.LIVE_CARD_OVERFLOW, LiveCardOverflow.class);
    }

    public LiveCardScrollScope liveCardScrollScope() {
        return config == null
                ? StoredValues.defaultValue(LiveCardScrollScope.class)
                : config.get(Settings.LIVE_CARD_SCROLL_SCOPE, LiveCardScrollScope.class);
    }

    /** Japanese reading mode actually in effect, honouring an in-progress cycle. */
    public String currentJapaneseReadingMode(String configuredMode) {
        String configured = safe(configuredMode);
        if (!"cycle".equals(configured)) return configured;
        String lastCycle = config == null
                ? Settings.LAST_JAPANESE_CYCLE_MODE.defaultValue
                : config.get(Settings.LAST_JAPANESE_CYCLE_MODE);
        return safe(lastCycle).isEmpty() ? SpotifyPlusConfig.JP_READING_ROMAJI_ONLY : safe(lastCycle);
    }

    public String defaultChineseMode(String configuredMode) {
        String configured = safe(configuredMode);
        ChineseMode mode = StoredValues.fromStored(ChineseMode.class, configured);
        if (mode == ChineseMode.OFF) return "";
        // Auto modes resolve per song where a document is known (ChineseAutoMode).
        if (mode == ChineseMode.AUTO || mode == ChineseMode.AUTO_EZA) return mode.storedLabel();
        if (mode != ChineseMode.CYCLE) return LyricsDisplayMode.normalizeChineseMode(configured);
        String lastCycle = config == null
                ? Settings.LAST_CHINESE_CYCLE_MODE.defaultValue
                : config.get(Settings.LAST_CHINESE_CYCLE_MODE);
        return LyricsDisplayMode.normalizeChineseMode(lastCycle);
    }

    /** Korean reading mode actually in effect, honouring an in-progress cycle. */
    public String currentKoreanMode(String configuredMode) {
        String configured = safe(configuredMode);
        if (!"cycle".equals(configured)) return KoreanDisplayMode.valueOfSetting(configured);
        String lastCycle = config == null
                ? Settings.LAST_KOREAN_CYCLE_MODE.defaultValue
                : config.get(Settings.LAST_KOREAN_CYCLE_MODE);
        return KoreanDisplayMode.valueOfSetting(lastCycle);
    }

    /** Cyrillic reading mode actually in effect, honouring an in-progress cycle. */
    public String currentCyrillicMode(String configuredMode) {
        String configured = safe(configuredMode);
        if (StoredValues.fromStored(CyrillicMode.class, configured) != CyrillicMode.CYCLE) {
            return configured;
        }
        String lastCycle = config == null
                ? Settings.LAST_CYRILLIC_CYCLE_MODE.defaultValue
                : config.get(Settings.LAST_CYRILLIC_CYCLE_MODE);
        return safe(lastCycle);
    }

    /** "Spotlight" animation style = zoom + glow the active line/word, no gradient fill. */
    public boolean spotlightAnimation() {
        return animationStyle().isSpotlight();
    }

    /** "Apple Music" animation style = the Apple-owned motion/blur/fade stack (R3). */
    public boolean appleAnimation() {
        return animationStyle().isApple();
    }

    private AnimationStyle animationStyle() {
        return config == null
                ? StoredValues.defaultValue(AnimationStyle.class)
                : config.get(Settings.ANIMATION_STYLE, AnimationStyle.class);
    }

    public boolean lineSyncFillTopDown() {
        return lineSyncFillMode() == LineSyncFill.TOP_TO_BOTTOM;
    }

    public boolean lineSyncFillSentence() {
        return lineSyncFillMode() == LineSyncFill.SENTENCE;
    }

    public LineSyncFill lineSyncFillMode() {
        return config == null
                ? StoredValues.fromStored(LineSyncFill.class, Settings.LINE_SYNC_FILL.defaultValue)
                : config.get(Settings.LINE_SYNC_FILL, LineSyncFill.class);
    }

    public BackgroundQuality backgroundQuality() {
        return config == null
                ? BackgroundQuality.DEFAULT
                : config.get(Settings.BACKGROUND_QUALITY, BackgroundQuality.class);
    }

    public float lineBlurQualityMultiplier() {
        return backgroundQuality().blurMultiplier();
    }
}
