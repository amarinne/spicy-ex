package com.eza.spicyex.settings.editor;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class EditorControlRendererTest {
    @Test public void hidesGroupTitleThatRepeatsActiveTabLabel() {
        assertNull(EditorControlRenderer.visibleGroupTitle("Text", "Text"));
        assertNull(EditorControlRenderer.visibleGroupTitle("Motion", "Motion"));
    }

    @Test public void keepsDistinctGroupTitleAndHandlesNulls() {
        assertEquals("Long lines", EditorControlRenderer.visibleGroupTitle("Long lines", "Text"));
        assertEquals("Text", EditorControlRenderer.visibleGroupTitle("Text", null));
        assertNull(EditorControlRenderer.visibleGroupTitle("", "Text"));
        assertNull(EditorControlRenderer.visibleGroupTitle(null, "Text"));
    }
}
