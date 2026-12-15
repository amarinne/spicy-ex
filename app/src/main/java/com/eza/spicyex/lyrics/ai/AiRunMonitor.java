package com.eza.spicyex.lyrics.ai;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** Receives the credential-free JSON body immediately before each provider dispatch. */
public interface AiRunMonitor {
    void onAttempt(String chunkId, int attempt, String wirePayload);

    /**
     * The reasoning trace an attempt came back with, after it returned.
     *
     * <p>Separate from {@link #onAttempt} because it arrives at the other end of the call and only
     * sometimes: a non-thinking model, or an endpoint that withholds the trace, simply never calls
     * this. Defaulted to nothing so a monitor that only watches outbound bodies stays a lambda.
     */
    default void onReasoning(String chunkId, int attempt, String reasoning) {
    }

    /**
     * Rows of a streamed attempt that already pass the row checks, while the call is still
     * arriving. Provisional: the final validation of the whole answer still decides what is kept
     * and stored. Called again with the longer list as more lines finish.
     */
    default void onPartialRows(String chunkId, List<AiResponseItem> rows) {
    }

    /** Count of streamed rows received so far in this chunk vs rows requested in this chunk. */
    default void onStreamProgress(String chunkId, int receivedRows, int totalRows) {
    }

    /** Publishes a provisional artifact with the rows seen across all chunks of this run. */
    static <T> AiRunMonitor withPartials(AiRunMonitor monitor, AiRunConfig config,
                                         Consumer<T> onPartial, Function<AiPaidRecord, T> project) {
        if (monitor == null || onPartial == null) return monitor;
        return new AiRunMonitor() {
            private final Map<String, String> shown = new LinkedHashMap<>();

            @Override public void onAttempt(String chunkId, int attempt, String wirePayload) {
                monitor.onAttempt(chunkId, attempt, wirePayload);
            }

            @Override public void onReasoning(String chunkId, int attempt, String reasoning) {
                monitor.onReasoning(chunkId, attempt, reasoning);
            }

            @Override public void onStreamProgress(String chunkId, int receivedRows, int totalRows) {
                monitor.onStreamProgress(chunkId, receivedRows, totalRows);
            }

            @Override public void onPartialRows(String chunkId, List<AiResponseItem> rows) {
                monitor.onPartialRows(chunkId, rows);
                for (AiResponseItem row : rows) shown.put(row.id, row.text);
                AiPaidRecord provisional = AiPaidRecord.begin(config, System.currentTimeMillis());
                shown.forEach(provisional::putItem);
                T artifact = project.apply(provisional);
                if (artifact != null) onPartial.accept(artifact);
            }
        };
    }
}
