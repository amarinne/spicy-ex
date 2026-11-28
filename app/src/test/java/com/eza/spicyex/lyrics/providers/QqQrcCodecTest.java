package com.eza.spicyex.lyrics.providers;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class QqQrcCodecTest {

    @Test
    public void roundTripsLyricAndTranslationFieldsWithXmlEntities() {
        String lyric = "[0,1200]Rock & \"Roll\"(0,1200)";
        String translation = "[00:00.00]Translated line";
        String payload = QqQrcCodec.encodeResponseForTest(lyric, translation);

        assertEquals(lyric, QqQrcCodec.decryptContent(payload));
        assertEquals(translation, QqQrcCodec.decryptTranslation(payload));
    }

    @Test
    public void handlesMissingOrCorruptPayloadsSafely() {
        assertEquals("", QqQrcCodec.decryptContent(null));
        assertEquals("", QqQrcCodec.decryptContent("not xml at all"));
        assertEquals("", QqQrcCodec.decryptContent("<content>zzzz</content>"));
        assertEquals("", QqQrcCodec.decryptTranslation("<content>0011223344556677</content>"));
    }

    @Test
    public void supportsCdataWrappedFields() {
        String lyric = "[100,500]你好(100,500)";
        String encoded = QqQrcCodec.encodeResponseForTest(lyric, null);
        String cdata = encoded.replace("<content>", "<content><![CDATA[")
                .replace("</content>", "]]></content>");

        assertEquals(lyric, QqQrcCodec.decryptContent(cdata));
        assertEquals("", QqQrcCodec.decryptTranslation(cdata));
    }
}
