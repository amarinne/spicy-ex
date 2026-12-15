package com.eza.spicyex.lyrics.language;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** A second download request while the worker runs must not reset its progress. */
public class LanguageModelPackRequestTest {
    private final Map<Field, Object> saved = new LinkedHashMap<>();

    @Before public void setUp() throws Exception {
        for (String name : new String[]{"appContext", "transientStatus", "downloadStarted"}) {
            Field field = LanguageModelPack.class.getDeclaredField(name);
            field.setAccessible(true);
            saved.put(field, field.get(null));
        }
        set("appContext", null);
    }

    @After public void tearDown() throws Exception {
        for (Map.Entry<Field, Object> item : saved.entrySet()) item.getKey().set(null, item.getValue());
    }

    @Test public void requestWhileDownloadingKeepsProgress() throws Exception {
        set("downloadStarted", true);
        set("transientStatus", new LanguageModelPack.DownloadStatus(
                LanguageModelPack.Phase.DOWNLOADING, 42, ""));
        LanguageModelPack.requestDownload();
        LanguageModelPack.DownloadStatus status = LanguageModelPack.status();
        assertEquals(LanguageModelPack.Phase.DOWNLOADING, status.phase);
        assertEquals(42, status.progressPercent);
    }

    @Test public void requestWithoutContextReportsAnErrorCode() throws Exception {
        set("downloadStarted", false);
        LanguageModelPack.clearTransientState();
        LanguageModelPack.requestDownload();
        LanguageModelPack.DownloadStatus status = LanguageModelPack.status();
        assertEquals(LanguageModelPack.Phase.ERROR, status.phase);
        assertEquals("NO_CONTEXT", status.errorCode);
    }

    private static void set(String name, Object value) throws Exception {
        Field field = LanguageModelPack.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }
}
