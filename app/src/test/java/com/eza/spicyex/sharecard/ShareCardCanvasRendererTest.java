package com.eza.spicyex.sharecard;

import com.eza.spicyex.sharecard.LyricsShareCardController.Design;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShareCardCanvasRendererTest {

    @Test
    public void paperDesignsRequestDarkSpotifyCodeBars() {
        assertTrue(ShareCardCanvasRenderer.onPaper(Design.POLAROID));
        assertTrue(ShareCardCanvasRenderer.onPaper(Design.TICKET));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.GLASS));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.CLASSIC));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.MINIMAL));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.POSTER));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.VINYL));
        assertFalse(ShareCardCanvasRenderer.onPaper(Design.SPOTLIGHT));
    }

    @Test
    public void codeSlotLiftsByCreditOffsetForEveryDesign() {
        for (Design design : Design.values()) {
            CodeSlot base = ShareCardCanvasRenderer.codeSlot(design, true, 0f);
            CodeSlot lifted = ShareCardCanvasRenderer.codeSlot(design, true, 48f);
            assertEquals(base.right, lifted.right, 0.001f);
            assertEquals(base.width, lifted.width, 0.001f);
            assertEquals(base.paper, lifted.paper);
            assertEquals(base.centreY - 48f, lifted.centreY, 0.001f);
        }
    }

    @Test
    public void quoteTopHonorsExplicitPositionAndDesignDefaults() {
        TextBox box = new TextBox(100f, 200f, 800f, 400f, 0, 0, false);

        assertEquals(200f, ShareCardCanvasRenderer.quoteTop(
                Design.GLASS, new TextStyle(TextAlign.AUTO, TextPos.TOP), box, 100f), 0.001f);
        assertEquals(350f, ShareCardCanvasRenderer.quoteTop(
                Design.GLASS, new TextStyle(TextAlign.AUTO, TextPos.MIDDLE), box, 100f), 0.001f);
        assertEquals(500f, ShareCardCanvasRenderer.quoteTop(
                Design.GLASS, new TextStyle(TextAlign.AUTO, TextPos.BOTTOM), box, 100f), 0.001f);

        // Design defaults under AUTO
        assertEquals(350f, ShareCardCanvasRenderer.quoteTop(
                Design.MINIMAL, new TextStyle(TextAlign.AUTO, TextPos.AUTO), box, 100f), 0.001f);
        assertEquals(500f, ShareCardCanvasRenderer.quoteTop(
                Design.POSTER, new TextStyle(TextAlign.AUTO, TextPos.AUTO), box, 100f), 0.001f);
        assertEquals(200f + 300f * 0.45f, ShareCardCanvasRenderer.quoteTop(
                Design.GLASS, new TextStyle(TextAlign.AUTO, TextPos.AUTO), box, 100f), 0.001f);
    }
}
