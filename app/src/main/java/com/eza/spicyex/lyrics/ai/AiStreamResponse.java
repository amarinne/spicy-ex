package com.eza.spicyex.lyrics.ai;

import static com.eza.spicyex.lyrics.ai.AiWireJson.objectOf;

import com.google.gson.JsonObject;

import java.util.function.Function;

/** Bounds streamed output and publishes progress for either provider wire format. */
abstract class AiStreamResponse implements AiHttp.StreamSink {
    private static final int REASONING_LIMIT =
            AiContract.MAX_RESPONSE_BODY_BYTES - AiContract.MAX_RESPONSE_BYTES;

    private final AiProvider.StreamListener listener;
    private final StringBuilder text = new StringBuilder();
    private final StringBuilder reasoning = new StringBuilder();
    private final long startedAtMs = System.currentTimeMillis();
    private long firstEventMs = -1L;
    private long firstContentMs = -1L;
    private long lastContentMs = -1L;
    private int events;
    private int lineNotices;
    private int notifiedReasoning;
    private long textBytes;
    private AiFinishReason finish;
    private AiUsage usage = AiUsage.UNREPORTED;

    AiStreamResponse(AiProvider.StreamListener listener) {
        this.listener = listener;
    }

    @Override public final void onData(String data) {
        long now = System.currentTimeMillis() - startedAtMs;
        events++;
        if (firstEventMs < 0) firstEventMs = now;
        JsonObject event = objectOf(data);
        if (event != null) readEvent(event, now);
    }

    abstract void readEvent(JsonObject event, long elapsedMs);

    final void readUsage(JsonObject event, String key, Function<JsonObject, AiUsage> parse) {
        if (event.has(key) && event.get(key).isJsonObject()) usage = parse.apply(event);
    }

    final void readFinish(String reason, Function<String, AiFinishReason> parse) {
        if (!reason.isEmpty()) finish = parse.apply(reason);
    }

    final void append(String piece, String thought, long elapsedMs) {
        if (!piece.isEmpty() && textBytes <= AiContract.MAX_RESPONSE_BYTES) {
            if (firstContentMs < 0) firstContentMs = elapsedMs;
            lastContentMs = elapsedMs;
            text.append(piece);
            textBytes += AiText.utf8Bytes(piece);
            // Publish only at a potential line or item boundary.
            if (textBytes <= AiContract.MAX_RESPONSE_BYTES && listener != null
                    && (piece.indexOf('\n') >= 0 || piece.indexOf('}') >= 0)) {
                lineNotices++;
                listener.onText(text.toString());
            }
        }
        if (!thought.isEmpty() && reasoning.length() < REASONING_LIMIT) {
            reasoning.append(thought);
            if (listener != null && reasoning.length() - notifiedReasoning >= 512) {
                notifiedReasoning = reasoning.length();
                listener.onReasoning(reasoning.toString());
            }
        }
    }

    AiProviderResult result(long bytes) {
        if (textBytes > AiContract.MAX_RESPONSE_BYTES) {
            return AiProviderResult.failed(AiProviderFailure.oversized(bytes));
        }
        if (finish == null) {
            return AiProviderResult.failed(AiProviderFailure.deliveryUnknown(
                    AiProviderFailure.Cause.NETWORK, 0).withHttp(0, "stream_ended"));
        }
        return AiProviderResult.ok(text.toString(), reasoning.toString(), usage, finish, bytes);
    }

    final String summary() {
        return "events=" + events + " firstEventMs=" + firstEventMs
                + " firstContentMs=" + firstContentMs + " lastContentMs=" + lastContentMs
                + " lineNotices=" + lineNotices + " textChars=" + text.length()
                + " reasoningChars=" + reasoning.length();
    }
}
