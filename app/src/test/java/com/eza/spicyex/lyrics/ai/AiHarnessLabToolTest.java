package com.eza.spicyex.lyrics.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.eza.spicyex.lyrics.session.LayerKind;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

/** Offline checks for the lab CLI: parsing, private-text refusal, caps, and metadata-only reports. */
public class AiHarnessLabToolTest {
    private static AiHarnessModelComparisonTool.LabFixture fixture(int rows) {
        AiHarnessModelComparisonTool.LabFixture fixture = new AiHarnessModelComparisonTool.LabFixture(
                "synthetic", "ja", "en", LayerKind.MEANING, false);
        for (int i = 0; i < rows; i++) {
            fixture.rows.add(new AiHarnessModelComparisonTool.LabRow("row_" + i,
                    "synthetic source " + i, "target", "song", null, AiLineClass.ORDINARY, null));
        }
        return fixture;
    }

    private static AiHarnessModelComparisonTool.LabOptions options(String instructions) {
        AiHarnessModelComparisonTool.LabOptions options =
                new AiHarnessModelComparisonTool.LabOptions();
        options.model = "fake-model";
        options.instructions = instructions;
        options.arm = "control";
        return options;
    }

    @Test public void fixtureFileAcceptsSimpleAndLedgerRowShapes() throws Exception {
        Path file = Files.createTempFile("ai-lab-fixtures-", ".json");
        try {
            String json = "{\"fixtures\":[{\"name\":\"mixed\",\"lang\":\"ja\",\"target\":\"en\","
                    + "\"rows\":[{\"source\":\"alpha\",\"class\":\"ordinary\",\"voice\":\"primary\"},"
                    + "{\"id\":\"r1#abcd\",\"s\":\"beta\",\"c\":\"adlib\",\"v\":\"background\","
                    + "\"p\":\"baseline\"}]},{\"name\":\"items\",\"items\":["
                    + "{\"id\":\"r0#1111\",\"s\":\"gamma\",\"c\":\"ordinary\",\"v\":null}]}]}";
            Files.write(file, json.getBytes(StandardCharsets.UTF_8));
            List<AiHarnessModelComparisonTool.LabFixture> fixtures =
                    AiHarnessModelComparisonTool.readLabFixtures(
                            Collections.singletonList(file.toString()));

            assertEquals(2, fixtures.size());
            AiHarnessModelComparisonTool.LabFixture mixed = fixtures.get(0);
            assertEquals("mixed", mixed.name);
            assertEquals("ja", mixed.lang);
            assertEquals(2, mixed.rows.size());
            assertEquals("alpha", mixed.rows.get(0).source);
            assertEquals("r1#abcd", mixed.rows.get(1).id);
            assertEquals(AiLineClass.ADLIB, mixed.rows.get(1).lineClass);
            assertEquals(AiVoiceHint.BACKGROUND, mixed.rows.get(1).voice);
            assertEquals("baseline", mixed.rows.get(1).baseline);
            assertEquals("gamma", fixtures.get(1).rows.get(0).source);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test public void emitTextPathInsideRepositoryIsRefused() throws Exception {
        try {
            AiHarnessModelComparisonTool.labPrivatePath("build/private-emit.jsonl", "--emit-text");
            fail("repository path accepted");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("outside"));
        }
    }

    @Test public void callCapStopsTheRepairDispatchAndRecordsWhy() {
        // A malformed first answer makes the runtime ask once more; the cap refuses that dispatch.
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.body("not json"));
        AiHarnessModelComparisonTool.LabExecution execution =
                AiHarnessModelComparisonTool.labRunFixture(fixture(3), options(""),
                        provider, null, 1);

        assertTrue(execution.log.stopped);
        assertEquals("max_calls", execution.log.stopReason);
        assertEquals(1, provider.calls.size());
        assertEquals(1, execution.report.get("providerCalls").getAsInt());
        assertTrue(execution.report.get("stopped").getAsBoolean());
        assertEquals("max_calls", execution.report.get("stopReason").getAsString());
    }

    @Test public void instructionsEnterTheRequestAndTheConfigurationIdentity() {
        FakeAiProvider first = new FakeAiProvider();
        FakeAiProvider second = new FakeAiProvider();
        AiHarnessModelComparisonTool.LabExecution plain =
                AiHarnessModelComparisonTool.labRunFixture(fixture(2),
                        options("Make the output natural."), first, null, 0);
        AiHarnessModelComparisonTool.LabExecution packed =
                AiHarnessModelComparisonTool.labRunFixture(fixture(2),
                        options("Make the output natural.\nKeep one person per song."),
                        second, null, 0);

        assertEquals("Make the output natural.", first.calls.get(0).request.instructions);
        assertNotEquals(plain.report.get("configId"), packed.report.get("configId"));
        assertEquals(plain.report.get("configId"),
                AiHarnessModelComparisonTool.labRunFixture(fixture(2),
                        options("Make the output natural."), new FakeAiProvider(), null, 0)
                        .report.get("configId"));
    }

    @Test public void reasoningTokensComeFromRawUsageAndStayUnknownWhenAbsent() {
        com.google.gson.JsonObject nested = com.google.gson.JsonParser.parseString(
                "{\"completion_tokens_details\":{\"reasoning_tokens\":42}}").getAsJsonObject();
        com.google.gson.JsonObject flat = com.google.gson.JsonParser.parseString(
                "{\"reasoning_tokens\":7}").getAsJsonObject();
        com.google.gson.JsonObject absent = com.google.gson.JsonParser.parseString(
                "{\"prompt_tokens\":10}").getAsJsonObject();

        assertEquals(42, AiHarnessModelComparisonTool.labReasoningTokens(nested).getAsInt());
        assertEquals(7, AiHarnessModelComparisonTool.labReasoningTokens(flat).getAsInt());
        assertEquals("unknown",
                AiHarnessModelComparisonTool.labReasoningTokens(absent).getAsString());
        assertEquals("unknown",
                AiHarnessModelComparisonTool.labReasoningTokens(null).getAsString());
    }

    @Test public void reportNeverCarriesRowText() {
        String source = "UNIQUE_SOURCE_TOKEN_9f3a";
        AiHarnessModelComparisonTool.LabFixture fixture = fixture(0);
        fixture.rows.add(new AiHarnessModelComparisonTool.LabRow("row_0", source, "target",
                "song", null, AiLineClass.ORDINARY, null));
        AiHarnessModelComparisonTool.LabExecution execution =
                AiHarnessModelComparisonTool.labRunFixture(fixture, options(""), new FakeAiProvider(),
                        null, 0);

        String report = execution.report.toString();
        assertFalse(report.contains(source));
        assertFalse(report.contains("will stay here"));
        assertTrue(execution.emit.toString().contains(source));
    }

    @Test public void trackContextEntersFixtureRequestAndDigestWithoutLeakingIntoReport() throws Exception {
        Path file = Files.createTempFile("ai-lab-context-", ".json");
        try {
            String json = "{\"fixtures\":["
                    + "{\"name\":\"top\",\"lang\":\"th\",\"target\":\"en\","
                    + "\"title\":\"UNIQUE_TITLE_1\",\"artist\":\"UNIQUE_ARTIST_1\",\"album\":\"UNIQUE_ALBUM_1\","
                    + "\"rows\":[{\"source\":\"alpha\"}]},"
                    + "{\"name\":\"nested\",\"lang\":\"th\",\"target\":\"en\","
                    + "\"context\":{\"title\":\"UNIQUE_TITLE_2\",\"artists\":[\"A1\",\"A2\"],\"album\":\"ALB2\"},"
                    + "\"rows\":[{\"source\":\"alpha\"}]}"
                    + "]}";
            Files.write(file, json.getBytes(StandardCharsets.UTF_8));
            List<AiHarnessModelComparisonTool.LabFixture> fixtures =
                    AiHarnessModelComparisonTool.readLabFixtures(
                            Collections.singletonList(file.toString()));

            FakeAiProvider withContext = new FakeAiProvider();
            AiHarnessModelComparisonTool.LabExecution execTop =
                    AiHarnessModelComparisonTool.labRunFixture(fixtures.get(0), options(""),
                            withContext, null, 0);
            AiHarnessModelComparisonTool.LabFixture plainFixture =
                    new AiHarnessModelComparisonTool.LabFixture("plain", "th", "en",
                            LayerKind.MEANING, false);
            plainFixture.rows.add(fixtures.get(0).rows.get(0));
            AiHarnessModelComparisonTool.LabExecution execPlain =
                    AiHarnessModelComparisonTool.labRunFixture(plainFixture,
                            options(""), new FakeAiProvider(), null, 0);

            assertEquals("UNIQUE_TITLE_1", withContext.calls.get(0).request.context.title);
            assertEquals(Collections.singletonList("UNIQUE_ARTIST_1"),
                    withContext.calls.get(0).request.context.artists);
            assertEquals("UNIQUE_ALBUM_1", withContext.calls.get(0).request.context.album);
            assertEquals(2, fixtures.get(1).context.artists.size());
            assertTrue(execTop.report.get("hasTrackContext").getAsBoolean());
            assertNotEquals(execTop.report.get("docDigest"), execPlain.report.get("docDigest"));
            String reportJson = execTop.report.toString();
            assertFalse(reportJson.contains("UNIQUE_TITLE_1"));
            assertFalse(reportJson.contains("UNIQUE_ARTIST_1"));
            assertFalse(reportJson.contains("UNIQUE_ALBUM_1"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test public void plainTextMeaningWireParsesCleanlyAndCapturesReasoningOnlyInEmit() {
        String trace = "PRIVATE_REASONING_TRACE_8c2b";
        FakeAiProvider provider = new FakeAiProvider((req, cfg, sig) ->
                AiProviderResult.ok("1. translated one\n2. translated two\n", trace,
                        AiUsage.of(120, 45), AiFinishReason.STOP, 80L));
        AiHarnessModelComparisonTool.LabExecution execution =
                AiHarnessModelComparisonTool.labRunFixture(fixture(2), options(""),
                        provider, null, 0);

        assertEquals(0, execution.report.get("structuralCalls").getAsInt());
        assertEquals(2, execution.report.get("acceptedRows").getAsInt());
        assertEquals(AiHarnessEpoch.MEANING, execution.report.get("harnessEpoch").getAsInt());
        assertEquals(trace.length(), execution.report.get("reasoningChars").getAsInt());
        assertEquals(AiContract.MAX_CONFIGURED_OUTPUT_TOKENS,
                execution.report.getAsJsonArray("calls").get(0).getAsJsonObject()
                        .get("outputTokenCap").getAsInt());
        assertEquals("none", execution.report.getAsJsonArray("calls").get(0).getAsJsonObject()
                .get("structural").getAsString());
        assertFalse(execution.report.toString().contains(trace));
        assertEquals(1, execution.emit.getAsJsonArray("reasoning").size());
        assertEquals(trace, execution.emit.getAsJsonArray("reasoning").get(0).getAsString());
    }

    @Test public void labTransportStreamsSseReasoningAndUsageOverOpenAiProvider() throws Exception {
        final String[] capturedBody = new String[1];
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 1,
                java.net.InetAddress.getByName("127.0.0.1"))) {
            Thread worker = new Thread(() -> {
                try (java.net.Socket socket = server.accept()) {
                    java.io.InputStream in = socket.getInputStream();
                    java.io.ByteArrayOutputStream headerBuf = new java.io.ByteArrayOutputStream();
                    int matched = 0;
                    int b;
                    while ((b = in.read()) != -1) {
                        headerBuf.write(b);
                        if ((matched == 0 || matched == 2) && b == '\r') matched++;
                        else if ((matched == 1 || matched == 3) && b == '\n') matched++;
                        else matched = (b == '\r') ? 1 : 0;
                        if (matched == 4) break;
                    }
                    String headers = new String(headerBuf.toByteArray(), StandardCharsets.US_ASCII);
                    int contentLength = 0;
                    for (String line : headers.split("\r\n")) {
                        if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                            contentLength = Integer.parseInt(line.substring(15).trim());
                        }
                    }
                    byte[] bodyBytes = new byte[contentLength];
                    int read = 0;
                    while (read < contentLength) {
                        int n = in.read(bodyBytes, read, contentLength - read);
                        if (n < 0) break;
                        read += n;
                    }
                    capturedBody[0] = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);

                    String sse = "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"THINK_STEP\"}}]}\n\n"
                            + "data: {\"choices\":[{\"delta\":{\"content\":\"1. line one\\n2. line two\\n\"}}]}\n\n"
                            + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],"
                            + "\"usage\":{\"prompt_tokens\":90,\"completion_tokens\":35,"
                            + "\"completion_tokens_details\":{\"reasoning_tokens\":14}}}\n\n"
                            + "data: [DONE]\n\n";
                    byte[] payload = sse.getBytes(StandardCharsets.UTF_8);
                    String response = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: text/event-stream; charset=utf-8\r\n"
                            + "Content-Length: " + payload.length + "\r\n"
                            + "Connection: close\r\n\r\n";
                    java.io.OutputStream out = socket.getOutputStream();
                    out.write(response.getBytes(StandardCharsets.US_ASCII));
                    out.write(payload);
                    out.flush();
                } catch (Exception ignored) {
                }
            }, "lab-sse-test-server");
            worker.setDaemon(true);
            worker.start();

            String endpoint = "http://127.0.0.1:" + server.getLocalPort() + "/v1";
            okhttp3.OkHttpClient client = new okhttp3.OkHttpClient();
            AiHarnessModelComparisonTool.RawUsage raw = new AiHarnessModelComparisonTool.RawUsage();
            AiOpenAiProvider provider = new AiOpenAiProvider(endpoint, () -> "test-key",
                    AiHarnessModelComparisonTool.labTransport(endpoint, client, raw));
            AiHarnessModelComparisonTool.LabOptions opts = options("Keep register.");
            opts.live = true;
            opts.endpoint = endpoint;
            opts.model = "deepseek-v4.1-flash";
            opts.providerVersion = "openai-v1+reasoning=high";

            AiHarnessModelComparisonTool.LabFixture fx = new AiHarnessModelComparisonTool.LabFixture(
                    "stream-test", "th", "en", LayerKind.MEANING, false,
                    new AiLyricContext("Faen", Collections.singletonList("Lipta"), "Faen"));
            fx.rows.add(new AiHarnessModelComparisonTool.LabRow("r0#1111", "src 0", "target",
                    "song", null, AiLineClass.ORDINARY, null));
            fx.rows.add(new AiHarnessModelComparisonTool.LabRow("r1#2222", "src 1", "target",
                    "song", null, AiLineClass.ORDINARY, null));

            AiHarnessModelComparisonTool.LabExecution exec =
                    AiHarnessModelComparisonTool.labRunFixture(fx, opts, provider, raw, 0);
            worker.join(5_000L);

            assertTrue(capturedBody[0].contains("\"reasoning_effort\":\"high\""));
            assertTrue(capturedBody[0].contains("\"include_reasoning\":true"));
            assertTrue(capturedBody[0].contains("\"stream\":true"));
            assertTrue(capturedBody[0].contains("Song: Faen"));
            assertTrue(capturedBody[0].contains("Lipta"));
            assertEquals(2, exec.report.get("acceptedRows").getAsInt());
            assertEquals(0, exec.report.get("structuralCalls").getAsInt());
            assertEquals(14, exec.report.get("reasoningTokens").getAsInt());
            assertEquals("THINK_STEP".length(), exec.report.get("reasoningChars").getAsInt());
            assertEquals(1, exec.report.get("wireCalls").getAsInt());
            com.google.gson.JsonObject call = exec.report.getAsJsonArray("calls").get(0)
                    .getAsJsonObject();
            assertTrue(call.get("streamed").getAsBoolean());
            assertTrue(call.get("firstEventMs").getAsLong() >= 0L);
            assertTrue(call.get("firstContentMs").getAsLong() >= 0L);
            assertFalse(exec.report.toString().contains("THINK_STEP"));
            assertEquals("THINK_STEP", exec.emit.getAsJsonArray("reasoning").get(0).getAsString());
        }
    }
}
