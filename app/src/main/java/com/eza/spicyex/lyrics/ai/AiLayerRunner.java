package com.eza.spicyex.lyrics.ai;

import java.util.List;

/**
 * Runs one layer's document end to end: reuse, plan, call, validate, store.
 *
 * <p>This is where money is spent, so the order of its decisions is the design. It asks the store
 * before it asks a provider, it stores each chunk the moment that chunk validates, and it treats
 * every exit — cancelled, failed, finished — as a point at which what has already been bought must
 * be written down. A run that lost a completed chunk because the track changed would charge the
 * owner twice for the same lines, and they would have no way to know it had happened.
 *
 * <p>It deliberately owns no threading, no lifecycle and no Android types. The lane decides when to
 * run and on which executor; this decides what a run costs.
 */
public final class AiLayerRunner {

    /** Inputs for one run. */
    public static final class Args {
        public AiRunConfig config;
        public AiProvider provider;
        public AiRecordStore store;
        /** Every enumerable row of the document, sent or not. */
        public List<AiLine> rows;
        public AiSignal signal;
        public AiRunMonitor monitor;
        /** False permits exact stored reuse but forbids a new provider dispatch. */
        public boolean allowProviderRequest = true;
        /** Only a user-requested retry may reopen terminal failures. */
        public boolean explicitRetry;
        public AiReplayIdentity replay;
        public AiSourceBinding binding;
        /** False sends canonical source alone; true permits the layer's existing baseline in p. */
        public boolean useBaseline = true;
        /** Null uses {@link AiWait#DEFAULT}. Tests inject a wait that does not sleep. */
        public AiWait wait;
        /** Clock seam, so a record's timestamps are assertable. */
        public long nowMs = System.currentTimeMillis();
    }

    /** Stored failures that a provider declined before any generation; see {@link #run}. */
    static boolean declinedBeforeGeneration(AiChunkFailure failure) {
        if (failure == null || failure.reason == null) return false;
        switch (failure.reason) {
            case AUTH_REJECTED:
            case QUOTA_EXHAUSTED:
            case MODEL_UNAVAILABLE:
            case REQUEST_REJECTED:
            case RATE_LIMITED:
                return true;
            case DELIVERY_UNKNOWN:
                // Recorded before 503/529 were classified as busy.
                return failure.status == 503 || failure.status == 529;
            default:
                return false;
        }
    }

    private AiLayerRunner() {
    }

    public static AiRunOutcome run(Args args) {
        AiRunConfig config = args.config;
        AiRecordStore store = args.store;

        // 1. Ask the store first. An identical finished answer must never be bought twice, and this
        //    is the check that makes revisiting a track free.
        AiPaidRecord stored = store == null ? null : store.read(config);
        if (stored != null && !stored.hasValidStoredItemsForRows(args.rows)) {
            return terminalProofFailure(stored);
        }
        if (stored != null && stored.planning != null && !stored.planning.isValid()) {
            return terminalProofFailure(stored);
        }
        if (stored != null && stored.isComplete() && !stored.isCompleteForRows(args.rows)) {
            return AiRunOutcome.failed(stored,
                    AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), false);
        }
        if (stored != null && stored.isComplete()) {
            if (args.replay != null) store.bind(stored, args.binding, args.replay);
            return AiRunOutcome.reused(stored);
        }

        if (args.replay != null && store != null) {
            AiPaidRecord compatible = store.readReplay(config, args.replay);
            if (config.matchesConfiguration(compatible)) {
                AiPaidRecord projected = args.replay.project(compatible);
                if (projected != null && projected.hasCompleteItemsForRows(args.rows)) {
                    store.bind(compatible, args.binding, args.replay);
                    return AiRunOutcome.reused(projected);
                }
            }
        }

        // 2. Plan before spending. Both refusals below happen with no call made.
        AiChunkPlan plan;
        AiChunkPlanner.Input input = plannerInput(args);
        boolean emptyUnspent = stored != null && stored.isEmptyUnspent();
        AiPlanningSnapshot planning = stored != null && !emptyUnspent && stored.planning != null
                ? stored.planning : AiPlanningSnapshot.capture(input.model);
        if (!planning.isValid()) return terminalProofFailure(stored);
        input.model = planning.model();
        try {
            plan = AiChunkPlanner.plan(input);
            if (stored != null && !stored.hasValidRetainedPlan(plan, input)) {
                AiChunkPlan recorded = stored.planning == null
                        ? AiChunkPlanner.recordedRoots(input, plan, stored) : null;
                if (recorded == null || !stored.hasValidRetainedPlan(recorded, input)) {
                    return terminalProofFailure(stored);
                }
                plan = recorded;
            }
            if (!dispatchesFit(args, input, plan.chunks, stored)) {
                return AiRunOutcome.failed(stored, AiChunkFailure.of(AiFailureReason.OVERSIZED), true);
            }
        } catch (AiOversizedException oversized) {
            return AiRunOutcome.failed(null, AiChunkFailure.of(AiFailureReason.OVERSIZED), true);
        }
        if (plan.isEmpty()) return AiRunOutcome.nothingToDo();
        if (stored != null && stored.hasTerminalFallback(plan)) return AiRunOutcome.reused(stored);
        if (stored != null && stored.hasTerminalRoots(plan) && !stored.hasTerminalOutput(plan)) {
            return terminalProofFailure(stored);
        }
        // Read-only terminal fallback replay precedes the dispatch gate and never rewrites usage.
        if (!args.allowProviderRequest) return AiRunOutcome.nothingToDo();
        // A failure that may have generated output (delivery unknown, truncation, an invalid
        // answer) waits for an explicit retry. A refusal that came before generation — key, quota,
        // model, request, busy — billed nothing, so the next automatic run simply asks again.
        // Making those sticky left every song played during a provider outage untranslated.
        boolean reopenDeclined = false;
        if (stored != null && !args.explicitRetry) {
            for (AiChunkRecord chunk : stored.chunks().values()) {
                if (chunk.status != AiChunkRecord.Status.FAILED) continue;
                if (!declinedBeforeGeneration(chunk.failure)) {
                    return AiRunOutcome.failed(stored, chunk.failure, true);
                }
                reopenDeclined = true;
            }
        }

        AiPaidRecord record = stored != null ? stored : AiPaidRecord.begin(config, args.nowMs);
        if (stored == null || emptyUnspent) record.planning = planning;
        record.replay = args.replay;
        // A record that failed before is resumable: its completed chunks stand, and only the failed
        // ones are reopened. An explicit retry is the only thing that reaches this line.
        if (args.explicitRetry || reopenDeclined) record.reopenFailedChunks();

        try {
            boolean durable = store == null || stored != null;
            boolean anyChunkFellBack = false;
            String[] committedAddress = new String[]{""};
            for (AiPlannedChunk chunk : plan.chunks) {
                ChunkRunResult result = runChunk(args, input, store, config, record,
                        chunk, durable, committedAddress);
                durable = result.durable;
                anyChunkFellBack |= result.fellBack;
                if (result.cancelReason != null) {
                    return stop(store, config, record, args, durable, result.cancelReason,
                            stored == null || emptyUnspent);
                }
                if (result.failure != null) {
                    if (isStorageFailure(result.failure)) {
                        return AiRunOutcome.failed(record, result.failure, durable);
                    }
                    record.status = AiPaidRecord.Status.FAILED;
                    if (!commit(store, config, record)) {
                        return storageCommitFailure(record);
                    }
                    return AiRunOutcome.failed(record, result.failure, true);
                }
            }

            // A run whose every chunk is terminal is finished even when some rows fell back —
            // display composes those rows from the baseline layer. The record deliberately does
            // not become COMPLETE in that case: satisfies() stays strict, so a half-AI answer can
            // never be reused as if it were a full one.
            record.status = record.satisfies(plan) ? AiPaidRecord.Status.COMPLETE
                    : anyChunkFellBack ? AiPaidRecord.Status.PARTIAL : record.status;
            if (!record.hasTerminalOutput(plan)) return terminalProofFailure(record);
            if (record.isComplete() && !record.isCompleteForRows(args.rows)) {
                record.status = AiPaidRecord.Status.PARTIAL;
                return AiRunOutcome.failed(record,
                        AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), durable);
            }
            if (!commit(store, config, record)) return storageCommitFailure(record);
            if (record.isComplete() && store != null && args.replay != null) {
                store.bind(record, args.binding, args.replay);
            }
            return AiRunOutcome.completed(record, durable);
        } finally {
            if (store != null) store.release(config);
        }
    }

    /** Result of one original or hierarchical child chunk. */
    private static final class ChunkRunResult {
        final boolean durable;
        final boolean fellBack;
        final AiChunkFailure failure;
        final String cancelReason;

        ChunkRunResult(boolean durable, boolean fellBack, AiChunkFailure failure,
                       String cancelReason) {
            this.durable = durable;
            this.fellBack = fellBack;
            this.failure = failure;
            this.cancelReason = cancelReason;
        }

        static ChunkRunResult done(boolean durable, boolean fellBack) {
            return new ChunkRunResult(durable, fellBack, null, null);
        }
    }

    /**
     * Runs one chunk, recursively replacing a true-ceiling truncation with smaller planned work.
     * Every state transition is committed before moving on, so resume never repeats a parent or a
     * completed child that was already billed.
     */
    private static ChunkRunResult runChunk(Args args, AiChunkPlanner.Input plannerInput,
                                           AiRecordStore store, AiRunConfig config,
                                           AiPaidRecord record, AiPlannedChunk chunk,
                                           boolean durable, String[] committedAddress) {
        AiChunkRecord previous = record.chunk(chunk.id);
        if (previous != null && previous.isTerminal()) {
            if (!record.hasProvenTerminalChunk(chunk)) {
                return new ChunkRunResult(durable, false,
                        new AiChunkFailure(AiFailureReason.PROTOCOL_INVALID, 0,
                                "invalid_terminal_proof"), null);
            }
            return ChunkRunResult.done(durable,
                    previous.status == AiChunkRecord.Status.COMPLETED_FALLBACK);
        }
        if (args.signal != null && args.signal.isAborted()) {
            return new ChunkRunResult(durable, false, null, args.signal.reason());
        }

        if (previous == null || previous.status != AiChunkRecord.Status.REPLANNED) {
            if (!dispatchFits(args, chunk)) {
                return new ChunkRunResult(durable, false,
                        AiChunkFailure.of(AiFailureReason.OVERSIZED), null);
            }
            AiRecordStore.Reservation reservation = reserve(store, config, record);
            if (!reservation.accepted()) {
                return new ChunkRunResult(durable, false, storageFailure(reservation), null);
            }
            AiChunkExecution execution;
            try {
                execution = AiChunkRuntime.executeChunk(
                        chunkArgs(args, chunk, previous, committedAddress[0]));
            } catch (AiCancelledException cancelled) {
                return new ChunkRunResult(durable, false, null, cancelled.reason);
            }

            record.account(previous, execution.record);
            record.lastAccessedAtMs = args.nowMs;
            if (execution.cancelReason != null) {
                record.putChunk(chunk.id, execution.record);
                return new ChunkRunResult(durable, false, null, execution.cancelReason);
            }
            if (!execution.ok && execution.failure.reason == AiFailureReason.TRUNCATED
                    && chunk.items.size() > 1) {
                execution.record.status = AiChunkRecord.Status.REPLANNED;
                record.putChunk(chunk.id, execution.record);
                record.status = AiPaidRecord.Status.PARTIAL;
                if (!commit(store, config, record)) {
                    return new ChunkRunResult(false, false,
                            AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), null);
                }
                durable = true;
                previous = execution.record;
            } else {
                record.putChunk(chunk.id, execution.record);
                if (!execution.ok) return new ChunkRunResult(durable, false, execution.failure, null);
                if (committedAddress[0].isEmpty() && !execution.committedAddress.isEmpty()) {
                    committedAddress[0] = execution.committedAddress;
                }
                for (AiResponseItem item : execution.items) record.putItem(item.id, item.text);
                boolean fellBack = !execution.fallbackRowIds.isEmpty();
                record.status = AiPaidRecord.Status.PARTIAL;
                if (!commit(store, config, record)) {
                    return new ChunkRunResult(false, fellBack,
                            AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), null);
                }
                return ChunkRunResult.done(true, fellBack);
            }
        }

        List<AiPlannedChunk> children = AiChunkPlanner.replan(plannerInput, chunk);
        if (children.isEmpty()) {
            previous.status = AiChunkRecord.Status.FAILED;
            previous.failure = AiChunkFailure.of(AiFailureReason.TRUNCATED);
            record.putChunk(chunk.id, previous);
            return new ChunkRunResult(durable, false, previous.failure, null);
        }

        boolean fellBack = false;
        for (AiPlannedChunk child : children) {
            ChunkRunResult childResult = runChunk(args, plannerInput, store, config, record, child,
                    durable, committedAddress);
            durable = childResult.durable;
            fellBack |= childResult.fellBack;
            if (childResult.cancelReason != null || childResult.failure != null) {
                return new ChunkRunResult(durable, fellBack, childResult.failure,
                        childResult.cancelReason);
            }
        }

        AiChunkRecord completedParent = record.chunk(chunk.id).copy();
        completedParent.status = fellBack ? AiChunkRecord.Status.COMPLETED_FALLBACK
                : AiChunkRecord.Status.COMPLETE;
        completedParent.failure = null;
        completedParent.fallbackRowIds.clear();
        for (AiPlannedChunk child : children) {
            AiChunkRecord childRecord = record.chunk(child.id);
            if (childRecord != null) completedParent.fallbackRowIds.addAll(childRecord.fallbackRowIds);
        }
        record.putChunk(chunk.id, completedParent);
        record.status = AiPaidRecord.Status.PARTIAL;
        if (!commit(store, config, record)) {
            return new ChunkRunResult(false, fellBack,
                    AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), null);
        }
        return ChunkRunResult.done(true, fellBack);
    }

    private static AiRunOutcome stop(AiRecordStore store, AiRunConfig config, AiPaidRecord record,
                                     Args args, boolean durable, String reason, boolean unusedPlanning) {
        // Partial, never failed: the run was stopped from outside, and the chunks it did finish
        // are valid answers that a resume must be allowed to keep.
        record.status = AiPaidRecord.Status.PARTIAL;
        record.lastAccessedAtMs = args.nowMs;
        if (unusedPlanning && record.isEmptyUnspent()) record.planning = null;
        boolean stored = commit(store, config, record);
        return AiRunOutcome.cancelled(record, stored, reason);
    }

    private static boolean commit(AiRecordStore store, AiRunConfig config, AiPaidRecord record) {
        return store == null || store.commit(config, record);
    }

    private static AiRecordStore.Reservation reserve(AiRecordStore store, AiRunConfig config,
                                                      AiPaidRecord record) {
        return store == null ? AiRecordStore.Reservation.admitted()
                : store.reserve(config, AiStorageBudget.maxRecordBytes(record));
    }

    private static AiChunkFailure storageFailure(AiRecordStore.Reservation reservation) {
        return AiChunkFailure.of(reservation.status == AiRecordStore.Reservation.Status.FULL
                ? AiFailureReason.STORAGE_FULL : AiFailureReason.STORAGE_UNAVAILABLE);
    }

    private static boolean isStorageFailure(AiChunkFailure failure) {
        return failure != null && (failure.reason == AiFailureReason.STORAGE_FULL
                || failure.reason == AiFailureReason.STORAGE_UNAVAILABLE);
    }

    private static AiRunOutcome storageCommitFailure(AiPaidRecord record) {
        return AiRunOutcome.failed(record,
                AiChunkFailure.of(AiFailureReason.STORAGE_UNAVAILABLE), false);
    }

    private static AiRunOutcome terminalProofFailure(AiPaidRecord record) {
        return AiRunOutcome.failed(record,
                new AiChunkFailure(AiFailureReason.PROTOCOL_INVALID, 0, "invalid_terminal_proof"), true);
    }

    private static boolean dispatchesFit(Args args, AiChunkPlanner.Input input,
                                         List<AiPlannedChunk> planned, AiPaidRecord record) {
        for (AiPlannedChunk chunk : planned) {
            AiChunkRecord held = record == null ? null : record.chunk(chunk.id);
            if (held != null && held.isTerminal()) continue;
            if (held != null && held.status == AiChunkRecord.Status.REPLANNED) {
                if (!dispatchesFit(args, input, AiChunkPlanner.replan(input, chunk), record)) return false;
            } else if (!dispatchFits(args, chunk)) return false;
        }
        return true;
    }

    /** Stored planning limits never waive the current provider's independent admission bounds. */
    private static boolean dispatchFits(Args args, AiPlannedChunk chunk) {
        AiModelLimits model = args.config.provider.model;
        return (model == null || chunk.estimatedInputTokens <= model.inputTokenLimit)
                && AiChunkPlanner.estimatedOutputTokens(chunk.sourceUtf8Bytes, chunk.items.size(), model)
                <= args.config.provider.callOutputTokens();
    }

    private static AiChunkPlanner.Input plannerInput(Args args) {
        AiChunkPlanner.Input input = new AiChunkPlanner.Input();
        input.rows = args.rows;
        input.target = args.config.provider.targetLang;
        input.model = args.config.provider.model;
        input.context = args.config.context;
        input.instructions = args.config.instructions;
        input.layer = args.config.layer;
        input.useSoundBaseline = args.useBaseline;
        input.useMeaningBaseline = args.useBaseline;
        input.baselineRefinement = args.config.provider.baselineRefinement;
        return input;
    }

    private static AiChunkRuntime.Args chunkArgs(Args args, AiPlannedChunk chunk,
                                                 AiChunkRecord previous,
                                                 String committedAddress) {
        AiChunkRuntime.Args runtimeArgs = new AiChunkRuntime.Args();
        runtimeArgs.provider = args.provider;
        runtimeArgs.chunk = chunk;
        runtimeArgs.config = args.config.provider;
        runtimeArgs.signal = args.signal;
        runtimeArgs.previous = previous;
        runtimeArgs.wait = args.wait;
        runtimeArgs.monitor = args.monitor;
        runtimeArgs.committedAddress = committedAddress;
        return runtimeArgs;
    }
}
