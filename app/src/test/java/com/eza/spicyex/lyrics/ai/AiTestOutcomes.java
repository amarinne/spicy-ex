package com.eza.spicyex.lyrics.ai;

/**
 * Test-only factory exposing package-private {@link AiRunOutcome} constructors to sibling
 * orchestration tests without widening production API surface.
 */
public final class AiTestOutcomes {
    private AiTestOutcomes() {}

    public static AiRunOutcome failed(AiChunkFailure failure, boolean durable) {
        return AiRunOutcome.failed(null, failure, durable);
    }

    public static AiRunOutcome completed(boolean durable) {
        return AiRunOutcome.completed(null, durable);
    }

    public static AiRunOutcome reused() {
        return AiRunOutcome.reused(null);
    }

    public static AiRunOutcome cancelled(String reason) {
        return AiRunOutcome.cancelled(null, true, reason);
    }

    public static AiRunOutcome nothingToDo() {
        return AiRunOutcome.nothingToDo();
    }
}
