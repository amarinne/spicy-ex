package com.eza.spicyex.lyrics.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.eza.spicyex.lyrics.session.LayerKind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The runtime is where money is actually spent, so these pin the spending rules rather than the
 * happy path: how many times one chunk may be paid for, which failures may be retried at all, and
 * that a call whose outcome is unknown is reported as unknown instead of quietly repeated.
 */
public class AiChunkRuntimeTest {

    private static final AiModelDescriptor MODEL = new AiModelDescriptor(
            "fake-model", "1", 32_768, 4_096, Collections.singletonList("generateContent"));

    private static final AiProviderConfig CONFIG = new AiProviderConfig(LayerKind.MEANING, null,
            "1", MODEL, "en", AiContract.PROMPT_VERSION, false);

    private static AiPlannedChunk chunk(String steering) {
        AiChunkPlanner.Input input = new AiChunkPlanner.Input();
        input.rows = Collections.singletonList(new AiLine("S0", AiLineClass.ORDINARY,
                AiSendDisposition.SENT, "hola", null, false, null, null));
        input.target = "en";
        input.model = MODEL;
        input.instructions = steering;
        return AiChunkPlanner.plan(input).chunks.get(0);
    }

    private static AiChunkRuntime.Args args(AiProvider provider, AiPlannedChunk chunk) {
        AiChunkRuntime.Args args = new AiChunkRuntime.Args();
        args.provider = provider;
        args.chunk = chunk;
        args.config = CONFIG;
        args.signal = new AiSignal();
        return args;
    }

    private static String answer(String text) {
        return "{\"items\":[{\"id\":\"S0\",\"t\":\"" + text + "\"}]}";
    }

    /** Records both monitor channels so a test can say what the panel would have been handed. */
    private static final class RecordingMonitor implements AiRunMonitor {
        final List<String> payloads = new ArrayList<>();
        final List<String> traces = new ArrayList<>();

        @Override public void onAttempt(String chunkId, int attempt, String wirePayload) {
            payloads.add(attempt + ":" + wirePayload);
        }

        @Override public void onReasoning(String chunkId, int attempt, String reasoning) {
            traces.add(attempt + ":" + reasoning);
        }
    }

    private static FakeAiProvider.Step thinking(final String rawText, final String reasoning,
                                                final AiFinishReason finish) {
        return (request, config, signal) ->
                AiProviderResult.ok(rawText, reasoning, AiUsage.of(4, 2), finish, 20L);
    }

    // --- attempts and repair -------------------------------------------------

    @Test
    public void arepairResendsByteIdenticalBytesAndTheSecondAttemptIsTheLast() {
        AiPlannedChunk steered = chunk(" Preserve names. ");
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[]}"),
                FakeAiProvider.body(answer("hello")));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, steered));

        assertTrue(result.ok);
        assertEquals(2, result.record.attempts);
        assertEquals(1, result.record.repairs);
        assertEquals(2, provider.calls.size());
        assertEquals(provider.calls.get(0).requestJson, provider.calls.get(1).requestJson);
        assertEquals(steered.requestJson, provider.calls.get(0).requestJson);
        assertEquals("Preserve names.", provider.calls.get(0).request.instructions);
        assertFalse("the first attempt is not a repair", provider.calls.get(0).config.repair);
        assertTrue("the second attempt carries the repair instruction",
                provider.calls.get(1).config.repair);
        assertTrue(provider.calls.get(1).config.systemPrompt()
                .contains(AiContract.TEXT_REPAIR_PROMPT));
    }

    @Test
    public void unchangedOutputIsAcceptedWithoutARepair() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.body(answer("hola")));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertTrue(result.ok);
        assertEquals(1, result.record.attempts);
        assertEquals(0, result.record.repairs);
        assertEquals(AiChunkRecord.Status.COMPLETE, result.record.status);
    }

    @Test
    public void aProviderReportedProtocolFailureGetsOneRepair() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.failure(AiProviderFailure.protocol("invalid_json")),
                FakeAiProvider.body(answer("hello")));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertTrue(result.ok);
        assertEquals(1, result.record.repairs);
        assertEquals(provider.calls.get(0).requestJson, provider.calls.get(1).requestJson);
    }

    @Test
    public void aterminalProtocolFailureNamesTheRowThatFailed() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body(answer("hello / world")),
                FakeAiProvider.body(answer("hello / world")));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertFalse(result.ok);
        assertEquals(AiFailureReason.PROTOCOL_INVALID, result.failure.reason);
        assertEquals("delimiter_mismatch:S0", result.failure.detail);
        assertEquals(2, provider.calls.size());
    }

    // --- terminal failures ---------------------------------------------------

    @Test
    public void deliveryUnknownAndRefusalAreTerminalWithoutRetry() {
        // Truncation is deliberately absent: with escalation headroom left it is a budget
        // failure that retries once, and without headroom it is pinned by
        // atruncationAtTheAbsoluteBoundIsTerminalWithoutAWastedCall above.
        List<Object[]> cases = new ArrayList<>();
        cases.add(new Object[]{FakeAiProvider.failure(AiProviderFailure.deliveryUnknown(
                AiProviderFailure.Cause.NETWORK, 0)), AiFailureReason.DELIVERY_UNKNOWN});
        cases.add(new Object[]{FakeAiProvider.body("{\"items\":[]}", AiUsage.of(1, 1),
                AiFinishReason.SAFETY), AiFailureReason.PROVIDER_REFUSED});
        cases.add(new Object[]{FakeAiProvider.body("{\"items\":[]}", AiUsage.of(1, 1),
                AiFinishReason.OTHER), AiFailureReason.PROVIDER_REFUSED});
        cases.add(new Object[]{FakeAiProvider.failure(AiProviderFailure.auth()),
                AiFailureReason.AUTH_REJECTED, false});
        cases.add(new Object[]{FakeAiProvider.failure(AiProviderFailure.quota()),
                AiFailureReason.QUOTA_EXHAUSTED, false});
        cases.add(new Object[]{FakeAiProvider.failure(AiProviderFailure.requestRejected(400)),
                AiFailureReason.REQUEST_REJECTED, false});
        cases.add(new Object[]{FakeAiProvider.failure(AiProviderFailure.modelUnavailable()),
                AiFailureReason.MODEL_UNAVAILABLE, false});

        for (Object[] testCase : cases) {
            FakeAiProvider provider = new FakeAiProvider((FakeAiProvider.Step) testCase[0]);
            AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
            assertFalse(result.ok);
            assertEquals(testCase[1], result.failure.reason);
            assertEquals("a terminal failure must not be retried", 1, provider.calls.size());
            // A refusal before generation bills nothing; anything that may have generated does.
            boolean charged = testCase.length < 3 || (Boolean) testCase[2];
            assertEquals("charged for " + testCase[1], charged, result.accountedTokens > 0);
        }
    }

    @Test
    public void acallThatNeverReturnsIsUnknownDeliveryAndIsChargedConservatively() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.neverReturns());
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.deadlineMs = 1L;
        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertFalse(result.ok);
        assertEquals(AiFailureReason.DELIVERY_UNKNOWN, result.failure.reason);
        assertEquals("never retried: it may already have been served and billed",
                1, result.record.attempts);
        assertTrue(result.record.usageEstimated);
        assertTrue(result.accountedTokens > 0);
    }

    // --- rate limiting -------------------------------------------------------

    @Test
    public void arateLimitRetriesOnceCapsTheWaitAndCountsAbsentUsageConservatively() {
        final List<Long> waits = new ArrayList<>();
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.failure(AiProviderFailure.rateLimited(90_000L)),
                FakeAiProvider.body(answer("hello"), AiUsage.UNREPORTED, AiFinishReason.STOP));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.wait = new AiWait() {
            @Override public void await(long millis, AiSignal signal) {
                waits.add(millis);
            }
        };

        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertTrue(result.ok);
        assertEquals(Collections.singletonList(30_000L), waits);
        assertEquals(2, result.record.attempts);
        assertTrue(result.record.usageEstimated);
        assertTrue(result.accountedTokens > 1_000L);
    }

    @Test
    public void arateLimitWithoutARetryAfterWaitsTheDefaultSecond() {
        final List<Long> waits = new ArrayList<>();
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.failure(AiProviderFailure.rateLimited(null)),
                FakeAiProvider.body(answer("hello")));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.wait = new AiWait() {
            @Override public void await(long millis, AiSignal signal) {
                waits.add(millis);
            }
        };
        AiChunkRuntime.executeChunk(args);
        assertEquals(Collections.singletonList(1_000L), waits);
    }

    @Test
    public void cancellingDuringTheRetryWaitReportsTheRateLimitWithoutACharge() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.failure(AiProviderFailure.rateLimited(30_000L)));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.wait = new AiWait() {
            @Override public void await(long millis, AiSignal signal) {
                throw new AiCancelledException("track_change");
            }
        };

        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertFalse(result.ok);
        assertEquals(AiFailureReason.RATE_LIMITED, result.failure.reason);
        assertEquals(1, result.record.attempts);
        assertEquals(0L, result.accountedTokens);
    }

    @Test
    public void aStatusZeroDeliveryFailureKeepsItsCause() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.failure(
                AiProviderFailure.deliveryUnknown(AiProviderFailure.Cause.TIMEOUT, 0)));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertEquals(AiFailureReason.DELIVERY_UNKNOWN, result.failure.reason);
        assertEquals("timeout", result.failure.detail);
    }

    @Test
    public void aRefusalKeepsItsStatusAndProviderCode() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.failure(
                AiProviderFailure.auth().withHttp(403, "TOS_VIOLATION")));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertEquals(AiFailureReason.AUTH_REJECTED, result.failure.reason);
        assertEquals(403, result.failure.status);
        assertEquals("TOS_VIOLATION", result.failure.detail);
    }

    // --- cancellation and resume ---------------------------------------------

    @Test
    public void anAlreadyCancelledRunNeverDispatches() {
        FakeAiProvider provider = new FakeAiProvider();
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.signal.abort("track_change");
        try {
            AiChunkRuntime.executeChunk(args);
            fail("expected a cancelled run to stop before dispatch");
        } catch (AiCancelledException cancelled) {
            assertEquals("track_change", cancelled.reason);
        }
        assertTrue(provider.calls.isEmpty());
    }

    @Test
    public void cancellingTheRunAbortsTheCallInFlight() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.neverReturns());
        final AiChunkRuntime.Args args = args(provider, chunk(null));
        args.deadlineMs = 5_000L;
        Thread canceller = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                args.signal.abort("track_change");
            }
        });
        canceller.start();

        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertFalse(result.ok);
        assertEquals(AiFailureReason.DELIVERY_UNKNOWN, result.failure.reason);
        assertEquals(1, provider.calls.size());
    }

    @Test
    public void acompletedChunkIsNeverResent() {
        AiChunkRuntime.Args args = args(new FakeAiProvider(), chunk(null));
        AiChunkRecord done = AiChunkRecord.forChunk(args.chunk);
        done.status = AiChunkRecord.Status.COMPLETE;
        args.previous = done;
        try {
            AiChunkRuntime.executeChunk(args);
            fail("expected a completed chunk to be refused");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("must not be resent"));
        }
    }

    @Test
    public void aresumedChunkReplaysTheSameBytesAndKeepsItsEarlierAccounting() {
        AiPlannedChunk chunk = chunk(null);
        AiChunkRecord failed = AiChunkRecord.forChunk(chunk);
        failed.status = AiChunkRecord.Status.FAILED;
        failed.attempts = 1;
        failed.inputTokens = 40;
        failed.outputTokens = 20;
        failed.usageEstimated = true;
        failed.failure = AiChunkFailure.of(AiFailureReason.DELIVERY_UNKNOWN);

        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.body(answer("hello")));
        AiChunkRuntime.Args args = args(provider, chunk);
        args.previous = failed;

        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertTrue(result.ok);
        assertEquals(chunk.requestJson, provider.calls.get(0).requestJson);
        assertEquals("the earlier attempt is not forgotten", 2, result.record.attempts);
        assertTrue(result.record.inputTokens > 40);
        assertTrue("earlier estimation stays visible", result.record.usageEstimated);
        assertEquals(AiChunkRecord.Status.COMPLETE, result.record.status);
        assertEquals("the caller's record is not mutated in place",
                AiChunkRecord.Status.FAILED, failed.status);
    }

    @Test
    public void aresumedChunkThatHasAlreadySpentItsAttemptsGetsNoMore() {
        AiPlannedChunk chunk = chunk(null);
        AiChunkRecord exhausted = AiChunkRecord.forChunk(chunk);
        exhausted.status = AiChunkRecord.Status.FAILED;
        exhausted.attempts = AiContract.MAX_ATTEMPTS;

        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.body(answer("hello")));
        AiChunkRuntime.Args args = args(provider, chunk);
        args.previous = exhausted;
        try {
            AiChunkRuntime.executeChunk(args);
            fail("expected the exhausted attempt budget to stop the run");
        } catch (IllegalStateException expected) {
            assertTrue(provider.calls.isEmpty());
        }
    }

    // --- accounting -----------------------------------------------------------

    @Test
    public void reportedUsageIsRecordedAsReportedAndNotMarkedEstimated() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body(answer("hello"), AiUsage.of(11, 7), AiFinishReason.STOP));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertTrue(result.ok);
        assertEquals(11, result.record.inputTokens);
        assertEquals(7, result.record.outputTokens);
        assertFalse(result.record.usageEstimated);
        assertEquals(18L, result.accountedTokens);
    }

    @Test
    public void ahalfReportedUsageIsTreatedAsUnreported() {
        FakeAiProvider provider = new FakeAiProvider(FakeAiProvider.body(answer("hello"),
                new AiUsage(11, null), AiFinishReason.STOP));
        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));
        assertTrue(result.ok);
        assertTrue(result.record.usageEstimated);
        assertEquals("the dispatched output budget stands in for the missing figure",
                AiChunkRuntime.initialOutputBudget(chunk(null), CONFIG.callOutputTokens()),
                result.record.outputTokens);
    }

    // --- row-level acceptance -------------------------------------------------

    private static AiPlannedChunk twoRowChunk() {
        AiChunkPlanner.Input input = new AiChunkPlanner.Input();
        input.rows = Arrays.asList(
                new AiLine("S0", AiLineClass.ORDINARY, AiSendDisposition.SENT, "hola", null,
                        false, null, null),
                new AiLine("S1", AiLineClass.ORDINARY, AiSendDisposition.SENT, "mundo", null,
                        false, null, null));
        input.target = "en";
        input.model = MODEL;
        return AiChunkPlanner.plan(input).chunks.get(0);
    }

    @Test
    public void aValidRowIsKeptAndOnlyTheFailedRowIsReasked() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[{\"id\":\"S0\",\"t\":\"hello\"}]}"),
                FakeAiProvider.body("{\"items\":[{\"id\":\"S1\",\"t\":\"world\"}]}"));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, twoRowChunk()));

        assertTrue(result.ok);
        assertEquals(AiChunkRecord.Status.COMPLETE, result.record.status);
        assertTrue(result.fallbackRowIds.isEmpty());
        assertEquals(2, result.record.attempts);
        assertEquals(1, result.record.repairs);
        assertEquals("both rows land in the merged output", 2, result.items.size());
        assertEquals("the re-ask carries exactly the failed row",
                "{\"context\":{\"title\":null,\"artists\":[],\"album\":null},"
                        + "\"target\":\"en\",\"items\":"
                        + "[{\"id\":\"S1\",\"c\":\"ordinary\",\"v\":null,\"s\":\"mundo\"}]}",
                provider.calls.get(1).requestJson);
    }

    @Test
    public void arowThatFailsAgainFallsBackInsteadOfFailingTheChunk() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[{\"id\":\"S0\",\"t\":\"hello\"},"
                        + "{\"id\":\"S1\",\"t\":\"a / b\"}]}"),
                FakeAiProvider.body("{\"items\":[{\"id\":\"S1\",\"t\":\"c / d\"}]}"));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, twoRowChunk()));

        assertTrue("one bad row must not discard its billed neighbour", result.ok);
        assertEquals(AiChunkRecord.Status.COMPLETED_FALLBACK, result.record.status);
        assertEquals(Collections.singletonList("S1"), result.fallbackRowIds);
        assertEquals(1, result.items.size());
        assertEquals("S0", result.items.get(0).id);
        assertEquals(2, provider.calls.size());
        assertTrue(result.accountedTokens > 0);
    }

    @Test
    public void anIdentityViolationStillRepairsTheWholeChunk() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[{\"id\":\"S0\",\"t\":\"hello\"},"
                        + "{\"id\":\"S9\",\"t\":\"intruder\"}]}"),
                FakeAiProvider.body(answer("hola")));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));

        assertTrue(result.ok);
        assertEquals("an unexpected id is a whole-response failure, so the full chunk is resent",
                2, provider.calls.size());
        assertEquals(chunk(null).requestJson, provider.calls.get(1).requestJson);
        assertEquals(2, result.record.attempts);
    }

    // --- truncation and escalation -------------------------------------------

    /**
     * The dispatched cap is the ceiling, so a truncation has nowhere larger to go.
     *
     * <p>This replaces an assertion that a truncation retried at double the cap. That ladder only
     * existed because the estimate was dispatched instead of the ceiling, and it made things worse
     * on real documents: a 58-row song started at 2860, truncated, climbed to 5720, truncated
     * again, and failed terminally without ever requesting the 8192 the endpoint allowed — one
     * escalation exhausts the shared attempt budget.
     */
    @Test
    public void aTruncationIsTerminalBecauseTheCapWasAlreadyTheCeiling() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[]}", AiUsage.of(40, 900),
                        AiFinishReason.LENGTH));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, chunk(null)));

        assertFalse(result.ok);
        assertEquals(AiFailureReason.TRUNCATED, result.failure.reason);
        assertEquals("no second attempt at a cap that cannot grow", 1, provider.calls.size());
        assertEquals(CONFIG.callOutputTokens(), provider.calls.get(0).config.maxOutputTokens);
        assertEquals("the truncated attempt is still billed", 900, result.record.outputTokens);
    }

    @Test
    public void atruncationAtTheAbsoluteBoundIsTerminalWithoutAWastedCall() {
        AiModelDescriptor small = new AiModelDescriptor("small", "1", 32_768,
                AiContract.MIN_CALL_OUTPUT_TOKENS, Collections.singletonList("generateContent"));
        AiProviderConfig config = new AiProviderConfig(LayerKind.MEANING, null, "1", small,
                "en", AiContract.PROMPT_VERSION, false);
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[]}", AiUsage.of(10, 512),
                        AiFinishReason.LENGTH));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        args.config = config;

        AiChunkExecution result = AiChunkRuntime.executeChunk(args);

        assertFalse(result.ok);
        assertEquals(AiFailureReason.TRUNCATED, result.failure.reason);
        assertEquals("no headroom means no second bill", 1, provider.calls.size());
        assertTrue(result.accountedTokens > 0);
    }

    /** A cap is a ceiling, not a charge: every call asks for the full bound it is allowed. */
    @Test
    public void everyCallDispatchesTheFullCeilingItIsAllowed() {
        FakeAiProvider provider = new FakeAiProvider();

        AiChunkRuntime.executeChunk(args(provider, chunk(null)));

        assertEquals(CONFIG.callOutputTokens(), provider.calls.get(0).config.maxOutputTokens);
        assertEquals(CONFIG.callOutputTokens(),
                AiChunkRuntime.initialOutputBudget(chunk(null), CONFIG.callOutputTokens()));
    }

    @Test
    public void theOutputCapIsTheLowerOfTheContractAndTheModel() {
        assertEquals(4_096, CONFIG.callOutputTokens());
        AiModelDescriptor generous = new AiModelDescriptor("big", "1", 1_000_000, 1_000_000,
                Collections.singletonList("generateContent"));
        AiProviderConfig config = new AiProviderConfig(LayerKind.MEANING, null, "1", generous,
                "en", AiContract.PROMPT_VERSION, false);
        assertEquals(AiContract.MAX_CONFIGURED_OUTPUT_TOKENS, config.callOutputTokens());
        AiModelDescriptor flash = new AiModelDescriptor("flash", "1", 1_000_000, 65_536,
                Collections.singletonList("generateContent"));
        assertEquals(65_536, new AiProviderConfig(LayerKind.MEANING, null, "1", flash, "en",
                AiContract.PROMPT_VERSION, false).callOutputTokens());
    }

    /**
     * The deadline has to outlast the work it is timing.
     *
     * <p>A flat minute expired while a reasoning model was still producing a full document, and a
     * deadline that fires after dispatch is DELIVERY_UNKNOWN — possibly billed, never retried
     * automatically, and the owner has to be asked. It scales with the budget now.
     */
    @Test
    public void theCallDeadlineScalesWithTheOutputBudget() {
        long small = AiContract.callDeadlineMs(AiContract.MIN_CALL_OUTPUT_TOKENS);
        long full = AiContract.callDeadlineMs(AiContract.MAX_CONFIGURED_OUTPUT_TOKENS);

        assertTrue("a bigger budget must be given longer", full > small);
        assertTrue("a full budget must outlast the old flat minute", full > 60_000L);
        assertEquals("and it stays bounded", AiContract.MAX_CALL_DEADLINE_MS, full);
        assertTrue("a small budget still gets the base allowance",
                small >= AiContract.CALL_DEADLINE_BASE_MS);
    }

    /**
     * No transport timeout may bind before the deadline the runtime is enforcing.
     *
     * <p>A completion is not streamed, so the read timeout is a flat ceiling on generation time
     * rather than a stall detector. When it sat below the deadline it was the real limit, and the
     * failure it produced was DELIVERY_UNKNOWN rather than a deliberate cancellation.
     */
    @Test
    public void noTransportTimeoutBindsBeforeTheRuntimeDeadline() {
        long longest = AiContract.callDeadlineMs(AiContract.MAX_CONFIGURED_OUTPUT_TOKENS);

        assertTrue("the derived deadline must never exceed the transport backstop",
                longest <= AiContract.MAX_CALL_DEADLINE_MS);
        assertTrue("a slow provider must get minutes, not one",
                AiContract.callDeadlineMs(2_000) > 120_000L);
    }

    // --- reasoning capture ---------------------------------------------------

    @Test
    public void aReturnedTraceIsReportedOncePerAttempt() {
        FakeAiProvider provider = new FakeAiProvider(
                thinking(answer("hello"), "kept the ad-lib", AiFinishReason.STOP));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        RecordingMonitor monitor = new RecordingMonitor();
        args.monitor = monitor;

        assertTrue(AiChunkRuntime.executeChunk(args).ok);

        assertEquals(1, monitor.payloads.size());
        assertEquals(Collections.singletonList("1:kept the ad-lib"), monitor.traces);
    }

    /**
     * The attempts worth reading a trace for are the ones that failed: the thinking was billed
     * either way, and it is what distinguishes a misread request from a chunk that ran out of room.
     */
    @Test
    public void aRejectedAttemptStillReportsWhatItWasThinking() {
        FakeAiProvider provider = new FakeAiProvider(
                thinking("not json at all", "first pass", AiFinishReason.STOP),
                thinking(answer("hello"), "second pass", AiFinishReason.STOP));
        AiChunkRuntime.Args args = args(provider, chunk(null));
        RecordingMonitor monitor = new RecordingMonitor();
        args.monitor = monitor;

        assertTrue(AiChunkRuntime.executeChunk(args).ok);

        assertEquals(Arrays.asList("1:first pass", "2:second pass"), monitor.traces);
    }

    @Test
    public void anAnswerWithoutAnyTraceReportsNothingAtAll() {
        AiChunkRuntime.Args args = args(new FakeAiProvider(), chunk(null));
        RecordingMonitor monitor = new RecordingMonitor();
        args.monitor = monitor;

        assertTrue(AiChunkRuntime.executeChunk(args).ok);

        assertEquals(1, monitor.payloads.size());
        assertTrue(monitor.traces.isEmpty());
    }

    @Test
    public void streamedLinesReachTheMonitorBeforeTheCallReturns() {
        final List<List<AiResponseItem>> partials = new ArrayList<>();
        AiProvider streaming = new AiProvider() {
            @Override public String id() {
                return "streaming";
            }

            @Override public AiModelListResult listModels(AiSignal signal) {
                return AiModelListResult.ok(Collections.singletonList(MODEL));
            }

            @Override public AiProviderResult generateChunk(AiProviderRequest request,
                                                            AiProviderConfig config,
                                                            AiSignal signal) {
                throw new AssertionError("the runtime must offer a stream listener");
            }

            @Override public AiProviderResult generateChunk(AiProviderRequest request,
                                                            AiProviderConfig config,
                                                            AiSignal signal,
                                                            StreamListener listener) {
                listener.onText("Here you go\n");
                listener.onText("Here you go\n1. hello\n");
                return AiProviderResult.ok("1. hello", AiUsage.of(4, 2), AiFinishReason.STOP, 8L);
            }
        };
        AiChunkRuntime.Args args = args(streaming, chunk(null));
        args.monitor = new AiRunMonitor() {
            @Override public void onAttempt(String chunkId, int attempt, String wirePayload) {
            }

            @Override public void onPartialRows(String chunkId, List<AiResponseItem> rows) {
                partials.add(rows);
            }
        };
        AiChunkExecution result = AiChunkRuntime.executeChunk(args);
        assertTrue(result.ok);
        assertEquals(1, partials.size());
        assertEquals("hello", partials.get(0).get(0).text);
    }

    @Test
    public void capturedAddressLineIsCarriedIntoTargetedReAskAndExecutionOutcome() {
        AiChunkPlanner.Input input = new AiChunkPlanner.Input();
        input.rows = Arrays.asList(
                new AiLine("S0", AiLineClass.ORDINARY, AiSendDisposition.SENT, "first", null,
                        false, null, null),
                new AiLine("S1", AiLineClass.ORDINARY, AiSendDisposition.SENT, "second", null,
                        false, null, null));
        input.target = "vi";
        input.model = MODEL;
        AiPlannedChunk twoRows = AiChunkPlanner.plan(input).chunks.get(0);

        FakeAiProvider provider = new FakeAiProvider(
                // Row 2 is omitted so targetedReAsk fires for S1.
                FakeAiProvider.body("Address: em → anh (ballad)\n1. dòng một\n"),
                FakeAiProvider.body("1. dòng hai\n"));
        AiChunkRuntime.Args runArgs = args(provider, twoRows);

        AiChunkExecution result = AiChunkRuntime.executeChunk(runArgs);

        assertTrue(result.ok);
        assertEquals("em → anh (ballad)", result.committedAddress);
        assertEquals(2, provider.calls.size());
        assertEquals("", provider.calls.get(0).request.committedAddress);
        assertEquals("em → anh (ballad)", provider.calls.get(1).request.committedAddress);
        assertTrue(AiTextWire.userTurn(provider.calls.get(1).request, LayerKind.MEANING)
                .contains("Committed address: em → anh (ballad)"));
    }

    @Test
    public void targetedReAskDeclinedBeforeGenerationBillsZeroTokens() {
        FakeAiProvider provider = new FakeAiProvider(
                FakeAiProvider.body("{\"items\":[{\"id\":\"S0\",\"t\":\"hello\"}]}",
                        AiUsage.of(10, 5), AiFinishReason.STOP),
                FakeAiProvider.failure(AiProviderFailure.rateLimited(null)));

        AiChunkExecution result = AiChunkRuntime.executeChunk(args(provider, twoRowChunk()));

        assertTrue(result.ok);
        assertEquals(AiChunkRecord.Status.COMPLETED_FALLBACK, result.record.status);
        assertEquals(2, provider.calls.size());
        assertEquals("declined re-ask must add zero tokens", 15L, result.accountedTokens);
        assertEquals(10, result.record.inputTokens);
        assertEquals(5, result.record.outputTokens);
        assertFalse("declined re-ask must not mark usage estimated", result.record.usageEstimated);
    }

    @Test
    public void cancellingBeforeTargetedReAskDoesNotDispatchOrFallback() {
        AiChunkRuntime.Args runArgs = args(null, twoRowChunk());
        FakeAiProvider provider = new FakeAiProvider((request, config, signal) -> {
            runArgs.signal.abort("track_change");
            return AiProviderResult.ok("{\"items\":[{\"id\":\"S0\",\"t\":\"hello\"}]}",
                    AiUsage.of(10, 5), AiFinishReason.STOP, 40L);
        });
        runArgs.provider = provider;

        AiChunkExecution result = AiChunkRuntime.executeChunk(runArgs);

        assertFalse(result.ok);
        assertEquals("track_change", result.cancelReason);
        assertEquals("attempt 2 must never dispatch after abort", 1, provider.calls.size());
        assertEquals(1, result.record.attempts);
        assertEquals(0, result.record.repairs);
        assertEquals("cancelled chunk must not become terminal COMPLETED_FALLBACK",
                AiChunkRecord.Status.FAILED, result.record.status);
        assertEquals("only attempt 1 tokens may be billed", 15L, result.accountedTokens);
    }
}
