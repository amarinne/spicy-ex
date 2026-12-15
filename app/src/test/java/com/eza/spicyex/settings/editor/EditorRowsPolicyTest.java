package com.eza.spicyex.settings.editor;

import com.eza.spicyex.Settings;

import org.junit.Test;

import java.lang.reflect.Method;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pins the pure layout, gating, and accessibility invariants owned by {@link EditorRows}.
 */
public class EditorRowsPolicyTest {

    @Test
    public void balancedLoneChipSpacerUsesSameHorizontalMarginsAsChips() {
        int[] margins = EditorRows.balancedSpacerMarginsDp();
        assertArrayEquals(
                new int[]{EditorRows.CHIP_HORIZONTAL_MARGIN_DP, EditorRows.CHIP_HORIZONTAL_MARGIN_DP},
                margins);
        assertEquals(3, margins[0]);
        assertEquals(3, margins[1]);
    }

    @Test
    public void liveCardSecondaryChoicesGateOnTransliterationAndTranslationSettings() {
        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Main only", false, false, null));
        assertEquals("Enable transliteration", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Transliteration", false, false, null));
        assertEquals("Enable translation", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Translation", false, false, null));
        assertEquals("Enable transliteration", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Both", false, false, null));

        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Transliteration", true, false, null));
        assertEquals("Enable translation", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Translation", true, false, null));
        assertEquals("Enable translation", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Both", true, false, null));

        assertEquals("Enable transliteration", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Transliteration", false, true, null));
        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Translation", false, true, null));
        assertEquals("Enable transliteration", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Both", false, true, null));

        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Transliteration", true, true, null));
        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Translation", true, true, null));
        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_SECONDARY_MODE, "Both", true, true, null));
    }

    @Test
    public void unrelatedSettingsNeverReportSecondaryLineUnavailability() {
        assertEquals("", EditorRows.choiceUnavailableReason(
                Settings.LIVE_CARD_WEIGHT, "Bold", false, false, null));
    }

    @Test
    public void unavailableChipsDimBelowIdleAndSelectedAlphas() {
        float unavailable = EditorRows.chipAlpha(false, true);
        float unavailableSelected = EditorRows.chipAlpha(true, true);
        float idle = EditorRows.chipAlpha(false, false);
        float selected = EditorRows.chipAlpha(true, false);

        assertEquals(unavailable, unavailableSelected, 0.0001f);
        assertTrue(unavailable < idle);
        assertTrue(idle < selected);
    }

    @Test
    public void toggleRowAccessibilityContractMatchesSwitchRole() {
        assertEquals("android.widget.Switch", EditorRows.TOGGLE_ACCESSIBILITY_CLASS);
        assertEquals("Show back button", EditorRows.toggleContentDescription("Show back button"));
        assertEquals("", EditorRows.toggleContentDescription(null));
    }

    @Test
    public void deadSectionLabelAndDividerHelpersAreRemoved() {
        for (Method method : EditorRows.class.getDeclaredMethods()) {
            assertFalse("addSectionLabel should stay removed",
                    "addSectionLabel".equals(method.getName()));
            assertFalse("addDivider should stay removed",
                    "addDivider".equals(method.getName()));
        }
    }
}
