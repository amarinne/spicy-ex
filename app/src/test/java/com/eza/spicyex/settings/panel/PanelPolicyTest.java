package com.eza.spicyex.settings.panel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.registry.ControlRegistry;
import com.eza.spicyex.settings.registry.ControlSpec;
import com.eza.spicyex.settings.registry.SettingsSnapshot;
import com.eza.spicyex.settings.registry.UiContext;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The panel's own policy: availability, commit timing, and rebuild scope.
 *
 * <p>Row visibility is not here: it lives in the control registry, which
 * {@code PanelVisibilityTest} covers.
 */
public class PanelPolicyTest {
    private static PanelStrings strings() {
        return new PanelStrings.MapStrings(Collections.emptyMap());
    }

    private static UiContext context(Object... settings) {
        java.util.Map<String, Object> values = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < settings.length; i += 2) {
            values.put(((Settings.Setting<?>) settings[i]).key, settings[i + 1]);
        }
        return new UiContext(false, false, false, new SettingsSnapshot(values), true);
    }

    @Test
    public void noRowIsDimmed() {
        assertFalse(PanelPolicy.unavailable(Settings.TRANSLATION_ENABLED));
        assertFalse(PanelPolicy.unavailable(Settings.TRANSLITERATION_ENABLED));
        assertFalse(PanelPolicy.unavailable(Settings.AI_ENABLED));
    }

    // --- Availability ---

    @Test
    public void liveCardSecondaryModeExplainsItsRequirements() {
        assertEquals("Enable transliteration", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.LIVE_CARD_SECONDARY_MODE,
                "Both", context(), strings()));
        assertEquals("Enable translation", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.LIVE_CARD_SECONDARY_MODE,
                "Both", context(Settings.TRANSLITERATION_ENABLED, true), strings()));
        assertEquals("", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.LIVE_CARD_SECONDARY_MODE,
                "Transliteration", context(Settings.TRANSLITERATION_ENABLED, true), strings()));
        assertEquals("", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.LIVE_CARD_SECONDARY_MODE,
                "Both", context(Settings.TRANSLITERATION_ENABLED, true,
                        Settings.TRANSLATION_ENABLED, true), strings()));
    }

    /** Android Auto offers the same secondary modes as the card, so it shares the requirement. */
    @Test
    public void autoSecondaryTextExplainsItsRequirementsLikeTheCard() {
        Settings.StringSetting auto = (Settings.StringSetting) Settings.AUTO_SECONDARY_TEXT;
        Settings.StringSetting card = (Settings.StringSetting) Settings.LIVE_CARD_SECONDARY_MODE;
        UiContext[] contexts = {
                context(),
                context(Settings.TRANSLITERATION_ENABLED, true),
                context(Settings.TRANSLATION_ENABLED, true),
                context(Settings.TRANSLITERATION_ENABLED, true, Settings.TRANSLATION_ENABLED, true)
        };
        for (UiContext context : contexts) {
            for (String value : auto.allowedValues) {
                assertEquals(value, PanelPolicy.optionUnavailableReason(card, value, context, strings()),
                        PanelPolicy.optionUnavailableReason(auto, value, context, strings()));
            }
        }
        assertEquals("Enable translation", PanelPolicy.optionUnavailableReason(
                auto, "Translation", context(), strings()));
        assertEquals("", PanelPolicy.optionUnavailableReason(auto, "Main only", context(), strings()));
    }

    @Test
    public void backgroundStyleAlwaysSelectable() {
        assertEquals("", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.BACKGROUND_STYLE,
                "Animated texture", context(), strings()));
        assertEquals("", PanelPolicy.optionUnavailableReason(
                (Settings.StringSetting) Settings.BACKGROUND_STYLE,
                "Gradient", context(), strings()));
    }

    // --- Commit policy / rebuild scope ---

    @Test
    public void commitPolicyMatchesCurrentBehavior() {
        assertEquals(CommitPolicy.CONFIRMING,
                PanelPolicy.commitPolicyFor(Settings.TRANSLATION_TARGET));
        assertEquals(CommitPolicy.DEBOUNCED,
                PanelPolicy.commitPolicyFor(Settings.SYNC_OFFSET_MS));
        assertEquals(CommitPolicy.IMMEDIATE,
                PanelPolicy.commitPolicyFor(Settings.TAP_SEEK_MODE));
        assertEquals(CommitPolicy.IMMEDIATE,
                PanelPolicy.commitPolicyFor(Settings.TRANSLATION_ENABLED));
    }

    /**
     * A setting that shows or hides panel rows must rebuild its section, or the rows stay stale
     * until the panel reopens. ANIMATION_STYLE moves a whole section and takes the full rebuild.
     */
    @Test
    public void everySettingThatChangesPanelRowsRebuildsItsSection() {
        Map<String, Object> allOn = new LinkedHashMap<>();
        for (Settings.Setting<?> setting : Settings.ALL) {
            if (setting instanceof Settings.BooleanSetting) allOn.put(setting.key, true);
        }
        List<Map<String, Object>> bases = new ArrayList<>();
        bases.add(new LinkedHashMap<>());
        bases.add(allOn);
        for (Map<String, Object> base : bases) {
            for (boolean pack : new boolean[]{true, false}) {
                List<String> before = visibleRows(base, pack);
                for (Settings.Setting<?> setting : Settings.ALL) {
                    for (Object value : candidateValues(setting)) {
                        Map<String, Object> changed = new LinkedHashMap<>(base);
                        changed.put(setting.key, value);
                        List<String> after = visibleRows(changed, pack);
                        if (after.equals(before)) continue;
                        assertTrue(setting.key + "=" + value + " changes panel rows but does not rebuild",
                                PanelPolicy.shouldRebuildSectionAfterChange(setting));
                        if (setting == Settings.ANIMATION_STYLE) continue;
                        for (String row : symmetricDifference(before, after)) {
                            assertTrue(setting.key + " changes " + row + " outside its own section",
                                    row.startsWith(setting.section.id + "/"));
                        }
                    }
                }
            }
        }
    }

    @Test
    public void cardTapModeRebuildsTheTapTargetRow() {
        assertTrue(PanelPolicy.shouldRebuildSectionAfterChange(Settings.LIVE_CARD_TAP_MODE));
    }

    private static List<Object> candidateValues(Settings.Setting<?> setting) {
        List<Object> values = new ArrayList<>();
        if (setting instanceof Settings.BooleanSetting) {
            values.add(true);
            values.add(false);
        } else if (setting instanceof Settings.StringSetting && setting.allowedValues != null) {
            values.addAll(setting.allowedValues);
        }
        return values;
    }

    private static List<String> visibleRows(Map<String, Object> values, boolean pack) {
        UiContext context = new UiContext(false, false, false, new SettingsSnapshot(values), pack);
        List<String> rows = new ArrayList<>();
        for (ControlSpec entry : ControlRegistry.visiblePanelControls(context)) {
            rows.add(entry.section.id + "/" + entry.rowId());
        }
        return rows;
    }

    private static List<String> symmetricDifference(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>();
        for (String row : a) if (!b.contains(row)) out.add(row);
        for (String row : b) if (!a.contains(row)) out.add(row);
        return out;
    }

    @Test
    public void rebuildScopeCoversGatingToggles() {
        assertTrue(PanelPolicy.shouldRebuildSectionAfterChange(Settings.TRANSLATION_ENABLED));
        assertTrue(PanelPolicy.shouldRebuildSectionAfterChange(Settings.LYRICS_SOURCE_MODE));
        assertTrue(PanelPolicy.shouldRebuildSectionAfterChange(Settings.JAPANESE_READING_MODE));
        // UI language takes the full rebuild path (every label changes), not the section path.
        assertFalse(PanelPolicy.shouldRebuildSectionAfterChange(Settings.UI_LANGUAGE));
        assertFalse(PanelPolicy.shouldRebuildSectionAfterChange(Settings.TAP_SEEK_MODE));
        assertFalse(PanelPolicy.shouldRebuildSectionAfterChange(Settings.CACHE_SIZE));
    }

    /**
     * A stray tap in an open language list must not change the interface language. Every
     * language-class picker commits only on an explicit Save; UI language is the one whose
     * accidental commitment re-renders the whole panel and reads as "the UI changed language on
     * its own".
     */
    @Test
    public void languageClassSelectorsCommitOnlyOnSave() {
        Settings.Setting<?>[] languageSelectors = {
                Settings.UI_LANGUAGE,
                Settings.TRANSLATION_TARGET,
                Settings.JAPANESE_READING_MODE,
                Settings.CHINESE_MODE,
                Settings.CHINESE_CHARACTER_FORM,
                Settings.KOREAN_ROMANIZATION,
                Settings.CYRILLIC_MODE
        };
        for (Settings.Setting<?> setting : languageSelectors) {
            assertTrue(setting.key + " must not commit on a stray tap",
                    PanelPolicy.isConfirmingSelector(setting));
            assertEquals(setting.key + " must be CONFIRMING",
                    CommitPolicy.CONFIRMING, PanelPolicy.commitPolicyFor(setting));
        }
    }

    @Test
    public void readingPageSwitchesCommitOnSave() {
        assertEquals(CommitPolicy.CONFIRMING, PanelPolicy.commitPolicyFor(Settings.CHINESE_TONES));
        assertEquals(CommitPolicy.CONFIRMING, PanelPolicy.commitPolicyFor(Settings.CYRILLIC_KEEP_SIGNS));
    }

    @Test
    public void ordinarySelectorsStillCommitImmediately() {
        assertFalse(PanelPolicy.isConfirmingSelector(Settings.CACHE_SIZE));
        assertEquals(CommitPolicy.IMMEDIATE, PanelPolicy.commitPolicyFor(Settings.CACHE_SIZE));
        assertEquals(CommitPolicy.IMMEDIATE, PanelPolicy.commitPolicyFor(Settings.TAP_SEEK_MODE));
        assertEquals(CommitPolicy.DEBOUNCED, PanelPolicy.commitPolicyFor(Settings.SYNC_OFFSET_MS));
    }

    @Test
    public void everyRegisteredPanelCompositeHasARenderer() {
        for (ControlSpec entry : ControlRegistry.panelControls()) {
            if (entry.compositeId == null) continue;
            assertTrue("Missing SettingsPanel renderer for composite " + entry.compositeId,
                    SettingsPanel.supportsComposite(entry.compositeId));
        }
    }
}
