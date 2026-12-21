package com.eza.spicyex.diagnostics;

import com.eza.spicyex.diagnostics.telemetry.DiagnosticReportContract;
import com.google.gson.JsonObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SpicyDiagnosticReportFactoryTest {
    @Test
    public void descriptionValidationBlocksShortGibberishAndSecrets() {
        assertEquals(DiagnosticReportContract.DescriptionIssue.TOO_SHORT,
                DiagnosticReportContract.validateDescription(""));
        assertEquals(DiagnosticReportContract.DescriptionIssue.TOO_SHORT,
                DiagnosticReportContract.validateDescription("vhhb"));
        assertEquals(DiagnosticReportContract.DescriptionIssue.TOO_SHORT,
                DiagnosticReportContract.validateDescription("aaaaaaaaaa"));
        String syntheticSecret = String.join("", "deepseek api ", "sk-", "abcdefghijklmnopqrstuvwxyz123456");
        assertEquals(DiagnosticReportContract.DescriptionIssue.CONTAINS_SECRET,
                DiagnosticReportContract.validateDescription(syntheticSecret));
        assertEquals(DiagnosticReportContract.DescriptionIssue.VALID,
                DiagnosticReportContract.validateDescription("无法使用"));
        assertEquals(DiagnosticReportContract.DescriptionIssue.VALID,
                DiagnosticReportContract.validateDescription("Timing is late after seeking."));
    }

    @Test
    public void descriptionValidationAllowsBenignBugDescriptionsMentioningKeysOrTokens() {
        String[] benignDescriptions = {
                "API key: not working after update",
                "api_key=redacted in logs, still getting 401",
                "api_key=expired error shown when switching tracks",
                "access_token=missing after Spotify restart",
                "Bearer authentication keeps timing out on Wi-Fi",
                "token: invalid error message appears on every song"
        };
        for (String description : benignDescriptions) {
            assertEquals("Benign description falsely blocked: " + description,
                    DiagnosticReportContract.DescriptionIssue.VALID,
                    DiagnosticReportContract.validateDescription(description));
        }
    }

    @Test
    public void draftRejectsLegacyStateAndTokenFields() {
        JsonObject root = minimalDraft();
        root.getAsJsonObject("productMetadata").addProperty("currentLyricState", "forbidden");
        assertTrue(SpicyDiagnosticReportFactory.containsForbiddenFields(root));
        assertNull(SpicyDiagnosticReportFactory.fromJson(root.toString()));

        root.getAsJsonObject("productMetadata").remove("currentLyricState");
        root.getAsJsonObject("rawDiagnostics").addProperty("token", "secret");
        assertNull(SpicyDiagnosticReportFactory.fromJson(root.toString()));
    }

    @Test
    public void githubDraftContainsPublicSummaryButNotPrivateDiagnostics() {
        JsonObject root = minimalDraft();
        root.getAsJsonObject("rawDiagnostics")
                .addProperty("diagnosticEventsAndLogs", "PRIVATE_CAPTURE_MARKER");
        SpicyDiagnosticReportFactory.Draft draft =
                SpicyDiagnosticReportFactory.fromJson(root.toString());
        assertNotNull(draft);
        assertTrue(draft.issueBody.contains("## Description"));
        assertTrue(draft.issueBody.contains("## Report details"));
        assertTrue(draft.issueBody.contains("## Diagnostic data"));
        assertTrue(draft.issueBody.contains("**Report ID:** `R1-00000000000000000000000002`"));
        assertTrue(draft.issueBody.contains(DiagnosticReportContract.DATA_POLICY_URL));
        assertTrue(draft.issueBody.contains("Test song"));
        assertTrue(draft.issueBody.contains("spotify:track:test"));
        assertFalse(draft.issueBody.contains("PRIVATE_CAPTURE_MARKER"));
        assertFalse(draft.issueBody.contains("PRIVATE LYRIC"));
        assertFalse(draft.issueBody.contains("diagnosticEventsAndLogs"));
    }

    @Test
    public void setupMetadataStatesRootIsNotRequired() {
        SpicySetupCheckPolicy.Result checks = SpicySetupCheckPolicy.resolve(
                new SpicySetupCheckPolicy.Input(
                        true, true, "lspatch", true, true,
                        "not_visible_or_missing", true, true, false, "disabled", true));

        JsonObject json = checks.toJson();

        assertEquals("not_required", json.get("rootRequirement").getAsString());
        assertEquals("lspatch", json.get("installationMode").getAsString());
        assertTrue(json.get("runtimeHookActive").getAsBoolean());
        assertFalse(json.has("rootAccessStatus"));
    }

    @Test
    public void jsonPreviewIsPrettyPrintedAndEquivalent() {
        JsonObject root = minimalDraft();
        String pretty = SpicyDiagnosticReportFactory.prettyJson(root.toString());

        assertTrue(pretty.contains("\n"));
        assertTrue(pretty.contains("  \"reportId\""));
        assertEquals(root, com.google.gson.JsonParser.parseString(pretty).getAsJsonObject());
    }

    @Test
    public void xposedFrameworkMetadataBoundsStringsAndClampsVersionCode() {
        JsonObject framework = SpicyDiagnosticReportFactory.xposedFrameworkJson(
                "LSPosed", "1.10.2", 7182L);
        assertEquals("LSPosed", framework.get("name").getAsString());
        assertEquals("1.10.2", framework.get("version").getAsString());
        assertEquals(7182L, framework.get("versionCode").getAsLong());

        JsonObject fallback = SpicyDiagnosticReportFactory.xposedFrameworkJson(null, null, -5L);
        assertEquals("", fallback.get("name").getAsString());
        assertEquals("", fallback.get("version").getAsString());
        assertEquals(0L, fallback.get("versionCode").getAsLong());

        assertEquals("", com.eza.spicyex.xposed.platform.XpLog.frameworkName());
        assertEquals("", com.eza.spicyex.xposed.platform.XpLog.frameworkVersion());
        assertEquals(0L, com.eza.spicyex.xposed.platform.XpLog.frameworkVersionCode());
    }

    @Test
    public void interruptedCaptureWithMissingDescriptionProducesValidDraft() {
        com.eza.spicyex.diagnostics.telemetry.DiagnosticCaptureStore.FinishedCapture capture =
                new com.eza.spicyex.diagnostics.telemetry.DiagnosticCaptureStore.FinishedCapture(
                        "R1-00000000000000000000000002",
                        "timing",
                        "",
                        1_700_000_000_000L,
                        1_700_000_005_000L,
                        "interrupted",
                        true,
                        false,
                        "{\"component\":\"lyrics\"}\n"
                );
        String resolved = SpicyDiagnosticReportFactory.resolvedCapturedDescription(capture);
        assertTrue(DiagnosticReportContract.validDescription(resolved));

        SpicySetupCheckPolicy.Result checks = SpicySetupCheckPolicy.resolve(
                new SpicySetupCheckPolicy.Input(
                        true, true, "lsposed", true, true,
                        "visible", true, true, false, "disabled", true));
        JsonObject product = minimalDraft().getAsJsonObject("productMetadata");
        product.addProperty("captureInterrupted", true);
        JsonObject ai = new JsonObject();
        ai.addProperty("enabled", false);

        SpicyDiagnosticReportFactory.Draft draft = SpicyDiagnosticReportFactory.assembleDraft(
                null, capture.reportId, capture.category, resolved, capture,
                new JsonObject(), checks, product, ai);

        assertNotNull(draft);
        assertEquals(resolved, draft.description);
        JsonObject parsed = com.google.gson.JsonParser.parseString(draft.json).getAsJsonObject();
        assertTrue(parsed.getAsJsonObject("productMetadata").get("captureInterrupted").getAsBoolean());
        assertTrue(parsed.getAsJsonObject("capture").get("interrupted").getAsBoolean());
        assertEquals("interrupted", parsed.getAsJsonObject("capture").get("outcome").getAsString());
        assertEquals("{\"component\":\"lyrics\"}\n",
                parsed.getAsJsonObject("rawDiagnostics").get("diagnosticEventsAndLogs").getAsString());
    }

    private static JsonObject minimalDraft() {
        JsonObject root = new JsonObject();
        root.addProperty("envelopeVersion", 1);
        root.addProperty("reportId", "R1-00000000000000000000000002");
        root.addProperty("product", "spicy_ex");
        root.addProperty("productReportVersion",
                DiagnosticReportContract.PRODUCT_REPORT_VERSION);
        root.addProperty("createdAtUtc", "2026-08-02T00:00:00Z");
        root.addProperty("category", "timing");
        root.addProperty("description", "Timing is late.");
        root.add("commonMetadata", new JsonObject());
        JsonObject product = new JsonObject();
        product.addProperty("flavor", "full");
        product.addProperty("runtimeStatus", "active");
        product.addProperty("runtimeBackend", "spicy");
        product.addProperty("hyperGlowBridgeStatus", "connected");
        JsonObject media = new JsonObject();
        media.addProperty("present", true);
        media.addProperty("trackUri", "spotify:track:test");
        media.addProperty("title", "Test song");
        media.addProperty("artist", "Test artist");
        media.addProperty("album", "Test album");
        media.addProperty("source", "network");
        media.addProperty("provider", "Spicy Lyrics");
        media.addProperty("language", "ja");
        media.addProperty("timingType", "Syllable");
        media.addProperty("lineIndex", 3);
        media.addProperty("originalLine", "PRIVATE LYRIC");
        media.addProperty("romanizedLine", "PRIVATE READING");
        media.addProperty("translatedLine", "PRIVATE TRANSLATION");
        media.addProperty("stateAgeMs", 50);
        product.add("currentMediaEvidence", media);
        root.add("productMetadata", product);
        root.add("capture", new JsonObject());
        JsonObject raw = new JsonObject();
        raw.addProperty("diagnosticEventsAndLogs", "");
        root.add("rawDiagnostics", raw);
        return root;
    }
}
