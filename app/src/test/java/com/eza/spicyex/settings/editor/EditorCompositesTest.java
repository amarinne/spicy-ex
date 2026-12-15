package com.eza.spicyex.settings.editor;

import com.eza.spicyex.settings.values.BackgroundEffect;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pins background-effect picker selection guards in {@link EditorComposites}. */
public class EditorCompositesTest {

    @Test
    public void tappingAlreadySelectedBackgroundEffectIsANoOp() {
        for (BackgroundEffect effect : BackgroundEffect.pickerValues()) {
            assertFalse("re-tapping " + effect + " must not reapply",
                    EditorComposites.shouldApplyFixedEffect(effect, effect));
        }
        assertFalse(EditorComposites.shouldApplyFixedEffect(null, BackgroundEffect.DEFAULT));
    }

    @Test
    public void tappingDifferentBackgroundEffectApplies() {
        BackgroundEffect first = BackgroundEffect.pickerValues().get(0);
        BackgroundEffect second = BackgroundEffect.pickerValues().get(1);
        assertTrue(EditorComposites.shouldApplyFixedEffect(second, first));
        assertTrue(EditorComposites.shouldApplyFixedEffect(first, second));
        assertTrue(EditorComposites.shouldApplyFixedEffect(first, null));
    }
}
