package com.eza.spicyex.diagnostics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DiagnosticJsonPreviewFormatterTest {
    @Test
    public void expandsMultilineDiagnosticsWithoutMutatingPayload() {
        JsonObject report = new JsonObject();
        report.addProperty("reportId", "R1-00000000000000000000000002");
        JsonObject raw = new JsonObject();
        raw.addProperty("diagnosticEventsAndLogs", "first event\nsecond event");
        raw.addProperty("crashExcerpt", "");
        raw.addProperty("lsposedModuleLines", "module line");
        JsonObject settings = new JsonObject();
        settings.addProperty("lyricsProvider", "automatic");
        raw.add("runtimeSettings", settings);
        report.add("rawDiagnostics", raw);
        String payload = report.toString();

        DiagnosticJsonPreviewFormatter.Preview preview =
                DiagnosticJsonPreviewFormatter.format(payload);

        assertNotNull(preview);
        assertEquals("first event\nsecond event", preview.diagnosticEventsAndLogs);
        assertEquals("module line", preview.lsposedModuleLines);
        assertFalse(preview.reportJson.contains("rawDiagnostics"));
        assertTrue(preview.runtimeSettingsJson.contains("\n"));
        assertEquals("", preview.aiJson);
        assertEquals(report, JsonParser.parseString(payload).getAsJsonObject());
    }

    @Test
    public void includesRawDiagnosticsAiPayloadsVerbatimInPreview() {
        JsonObject report = new JsonObject();
        report.addProperty("reportId", "R1-00000000000000000000000002");
        report.addProperty("productReportVersion", 4);
        JsonObject raw = new JsonObject();
        raw.addProperty("diagnosticEventsAndLogs", "");
        raw.addProperty("crashExcerpt", "");
        raw.addProperty("lsposedModuleLines", "");
        raw.add("runtimeSettings", new JsonObject());
        JsonObject ai = new JsonObject();
        ai.addProperty("enabled", true);
        ai.addProperty("provider", "custom");
        ai.addProperty("endpointHost", "api.deepseek.com");
        ai.addProperty("model", "deepseek-v4-flash");
        JsonObject probeTrace = new JsonObject();
        probeTrace.addProperty("request", "{\"prompt\":\"probe request\"}");
        probeTrace.addProperty("response", "{\"items\":[{\"id\":\"P0\"}]}");
        ai.add("probeTrace", probeTrace);
        com.google.gson.JsonArray attempts = new com.google.gson.JsonArray();
        JsonObject attempt = new JsonObject();
        attempt.addProperty("phase", "failed");
        attempt.addProperty("payload", "{\"lyrics\":\"sample lyric line\"}");
        attempts.add(attempt);
        ai.add("meaningAttempts", attempts);
        raw.add("ai", ai);
        report.add("rawDiagnostics", raw);

        DiagnosticJsonPreviewFormatter.Preview preview =
                DiagnosticJsonPreviewFormatter.format(report.toString());

        assertNotNull(preview);
        assertFalse(preview.aiJson.isEmpty());
        assertTrue(preview.aiJson.contains("api.deepseek.com"));
        assertTrue(preview.aiJson.contains("probeTrace"));
        assertTrue(preview.aiJson.contains("meaningAttempts"));
        assertTrue(preview.aiJson.contains("sample lyric line"));
        assertEquals(ai, JsonParser.parseString(preview.aiJson).getAsJsonObject());
    }

    @Test
    public void malformedPayloadFallsBackSafely() {
        assertNull(DiagnosticJsonPreviewFormatter.format("not-json"));
    }
}
