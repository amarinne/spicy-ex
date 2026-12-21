package com.eza.spicyex.lyrics.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.lyrics.session.LayerKind;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.Okio;
import okio.Source;
import okio.Timeout;

/** Regression tests for AiEndpoint validation, AiHttp safe pre-dispatch rejection, redirect policy, and SSE streaming. */
public class AiHttpSecurityAndStreamTest {

    private OkHttpClient savedClient;

    @After
    public void restoreClient() throws Exception {
        if (savedClient != null) {
            clientField().set(null, savedClient);
            savedClient = null;
        }
    }

    private static Field clientField() throws Exception {
        Field field = AiHttp.class.getDeclaredField("client");
        field.setAccessible(true);
        return field;
    }

    private void swapClient(OkHttpClient replacement) throws Exception {
        if (savedClient == null) savedClient = AiHttp.client();
        clientField().set(null, replacement);
    }

    // --- Bug #2: AiEndpoint port bounds & AiHttp safe IllegalArgumentException handling ---

    @Test
    public void endpointValidationRejectsOutOfRangePorts() {
        assertEquals(AiEndpoint.Problem.MALFORMED,
                AiEndpoint.validate("https://example.com:99999/v1").problem);
        assertEquals(AiEndpoint.Problem.MALFORMED,
                AiEndpoint.validate("https://example.com:0/v1").problem);
        assertEquals(AiEndpoint.Problem.MALFORMED,
                AiEndpoint.validate("http://127.0.0.1:65536/v1").problem);

        AiEndpoint.Validated validHttps = AiEndpoint.validate("https://example.com:8443/v1/");
        assertTrue(validHttps.ok());
        assertEquals("https://example.com:8443/v1", validHttps.normalized);

        AiEndpoint.Validated validLoopback = AiEndpoint.validate("http://127.0.0.1:11434/v1");
        assertTrue(validLoopback.ok());
        assertEquals("http://127.0.0.1:11434/v1", validLoopback.normalized);
    }

    @Test
    public void invalidHeaderOrUrlReturnsRequestRejectedWithoutLeakingSecretOrBilling() {
        String leakySecret = "AIzaSy-SUPER-SECRET-KEY\u00A0tail";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-goog-api-key", leakySecret);

        AiHttp.Result postResult = AiHttp.postJson("https://example.invalid/v1",
                headers, "{}", null, 4096);
        assertFalse(postResult.ok());
        assertNotNull(postResult.failure);
        assertEquals(AiProviderFailure.Kind.REQUEST_REJECTED, postResult.failure.kind);
        assertEquals(0, postResult.failure.status);
        assertFalse(postResult.failure.detail.contains("SUPER-SECRET"));

        AiHttp.Result streamResult = AiHttp.postJsonStream("https://example.invalid/v1",
                headers, "{}", null, 4096, data -> { });
        assertFalse(streamResult.ok());
        assertEquals(AiProviderFailure.Kind.REQUEST_REJECTED, streamResult.failure.kind);

        AiHttp.Result badUrlResult = AiHttp.get("https://example.com:99999/v1",
                Collections.emptyMap(), null, 4096);
        assertFalse(badUrlResult.ok());
        assertEquals(AiProviderFailure.Kind.REQUEST_REJECTED, badUrlResult.failure.kind);

        // End-to-end through AiGeminiProvider + AiChunkRuntime: zero tokens accounted.
        AiModelDescriptor model = new AiModelDescriptor("gemini-3.1-flash-lite", "1",
                32_768, 4_096, Collections.singletonList("generateContent"));
        AiChunkPlanner.Input planInput = new AiChunkPlanner.Input();
        planInput.rows = Collections.singletonList(new AiLine("S0", AiLineClass.ORDINARY,
                AiSendDisposition.SENT, "hola", null, false, null, null));
        planInput.target = "en";
        planInput.model = model;
        AiPlannedChunk chunk = AiChunkPlanner.plan(planInput).chunks.get(0);

        AiChunkRuntime.Args args = new AiChunkRuntime.Args();
        args.provider = new AiGeminiProvider(() -> leakySecret);
        args.chunk = chunk;
        args.config = new AiProviderConfig(LayerKind.MEANING, null, "v1beta",
                model, "en", AiContract.PROMPT_VERSION, false);
        args.signal = new AiSignal();

        AiChunkExecution execution = AiChunkRuntime.executeChunk(args);
        assertFalse(execution.ok);
        assertEquals(AiFailureReason.REQUEST_REJECTED, execution.failure.reason);
        assertEquals("pre-dispatch invalid header must bill zero tokens",
                0L, execution.accountedTokens);
        assertEquals(0, execution.record.inputTokens);
        assertEquals(0, execution.record.outputTokens);
    }

    // --- Bug #9: Bounded SSE reading, UTF-8 byte counting, BOM & multi-line data events ---

    private static Response sseResponse(ResponseBody body) {
        return new Response.Builder()
                .request(new Request.Builder().url("https://example.invalid/stream").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build();
    }

    @Test
    public void sseStreamParsesMultiLineDataEventsAndLeadingBom() throws IOException {
        String sse = "\uFEFFdata: {\"part\":1,\n"
                + "data: \"text\":\"hello\"}\n"
                + "\n"
                + ": keepalive comment\n"
                + "data: {\"part\":2}\n"
                + "\n"
                + "data: [DONE]\n"
                + "\n";
        List<String> events = new ArrayList<>();
        Response response = sseResponse(
                ResponseBody.create(sse, MediaType.get("text/event-stream; charset=utf-8")));

        AiHttp.Result result = AiHttp.readStream(response, 4096, events::add, 4096L);

        assertTrue(result.ok());
        assertTrue(result.streamed);
        assertEquals(2, events.size());
        assertEquals("{\"part\":1,\n\"text\":\"hello\"}", events.get(0));
        assertNotNull(AiWireJson.objectOf(events.get(0)));
        assertEquals("{\"part\":2}", events.get(1));
    }

    @Test
    public void sseStreamCountsUtf8BytesAndStopsRunawayLineWithoutBufferingPastCap()
            throws IOException {
        // 3-byte CJK chars: 10 chars = 30 UTF-8 bytes (+ "data: " 6 bytes + "\n" 1 byte = 37 bytes).
        String cjk = "data: 漢漢漢漢漢漢漢漢漢漢\n\n";
        int utf8Length = cjk.getBytes(StandardCharsets.UTF_8).length;
        assertTrue("UTF-8 bytes exceed char count", utf8Length > cjk.length());

        // Cap below UTF-8 byte count (30) but above UTF-16 char count (18): must fail OVERSIZED.
        Response cjkResponse = sseResponse(
                ResponseBody.create(cjk, MediaType.get("text/event-stream; charset=utf-8")));
        AiHttp.Result cjkResult = AiHttp.readStream(cjkResponse, 4096, data -> { }, 24L);
        assertFalse(cjkResult.ok());
        assertEquals(AiProviderFailure.Kind.OVERSIZED, cjkResult.failure.kind);

        // Runaway stream with NO newline: must fail OVERSIZED without reading past the cap window.
        final AtomicLong bytesProduced = new AtomicLong();
        final long cap = 512L;
        Source endlessNoNewline = new Source() {
            @Override public long read(Buffer sink, long byteCount) {
                int chunk = (int) Math.min(byteCount, 256L);
                byte[] fill = new byte[chunk];
                java.util.Arrays.fill(fill, (byte) 'a');
                sink.write(fill);
                bytesProduced.addAndGet(chunk);
                return chunk;
            }

            @Override public Timeout timeout() {
                return Timeout.NONE;
            }

            @Override public void close() { }
        };
        Response runaway = sseResponse(ResponseBody.create(
                MediaType.get("text/event-stream"), -1L, Okio.buffer(endlessNoNewline)));
        AiHttp.Result runawayResult = AiHttp.readStream(runaway, 4096, data -> { }, cap);
        assertFalse(runawayResult.ok());
        assertEquals(AiProviderFailure.Kind.OVERSIZED, runawayResult.failure.kind);
        assertTrue("must not buffer unboundedly: read " + bytesProduced.get(),
                bytesProduced.get() <= cap + 8192L);
    }

    // --- Bug #12: Redirects disabled to prevent HTTPS -> HTTP cleartext downgrade ---

    @Test
    public void httpClientDisablesRedirectsAndNeverFollowsHttpsToHttpDowngrade() throws Exception {
        OkHttpClient production = AiHttp.client();
        assertFalse(production.followSslRedirects());
        assertFalse(production.followRedirects());

        AtomicInteger calls = new AtomicInteger();
        OkHttpClient intercepted = production.newBuilder()
                .addInterceptor(chain -> {
                    calls.incrementAndGet();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(307)
                            .message("Temporary Redirect")
                            .header("Location", "http://cleartext.example.invalid/v1/chat/completions")
                            .body(ResponseBody.create("", MediaType.get("application/json")))
                            .build();
                })
                .build();
        swapClient(intercepted);

        AiHttp.Result result = AiHttp.postJson("https://gateway.example.invalid/v1/chat/completions",
                Collections.singletonMap("Authorization", "Bearer sk-test"),
                "{}", null, 4096);

        assertEquals(307, result.status);
        assertEquals("must not follow redirect to cleartext HTTP", 1, calls.get());
    }
}
