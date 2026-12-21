package com.eza.spicyex.lyrics.processing;

import android.content.Context;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.ai.AiLiveMonitor;
import com.eza.spicyex.lyrics.ai.AiRequestLiveState;
import com.eza.spicyex.lyrics.ai.AiRunMonitor;
import com.eza.spicyex.lyrics.ai.AiRunOutcome;
import com.eza.spicyex.lyrics.ai.AiRuntimeFailureLog;
import com.eza.spicyex.lyrics.ai.AiSettings;
import com.eza.spicyex.lyrics.ai.AiSignal;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.xposed.platform.XpLog;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.OkHttpClient;

/**
 * Per-lane run lifecycle, HTTP/AI cancellation, guarded surface posting, and standardized AI
 * request telemetry/settlement shared by {@link LyricsSoundLane} and {@link LyricsMeaningLane}.
 *
 * <p>Owns: sequence retirement, active HTTP call-tag cancellation, active {@link AiSignal}
 * tracking, guarded callback posting, and allowlisted AI live-state/diagnostics settlement.
 * Does not own: lane-specific work selection, batching, coalescing, or artifact composition.
 * Each lane constructs its own instance, keeping Sound and Meaning strictly independent.
 */
final class DerivedLaneRuntime {
    /** Dispatches a lane callback onto the owning surface. */
    interface Poster {
        void post(Runnable action);
    }

    /** Where the lane reads AI configuration from; one source per lane instance. */
    interface AiSettingsSource {
        AiSettings create(Context context);
    }

    /** Cancels in-flight HTTP calls tagged with a retired run's tag. */
    interface TagCanceller {
        void cancel(OkHttpClient http, String cancelTag);
    }

    /** Active cancellation handle and live monitor for one AI attempt. */
    static final class AiAttempt {
        final AiSignal signal;
        final AiRunMonitor monitor;

        AiAttempt(AiSignal signal, AiRunMonitor monitor) {
            this.signal = signal;
            this.monitor = monitor;
        }
    }

    private final Context context;
    private final OkHttpClient http;
    private final LayerKind kind;
    private final String logTag;
    private final String aiComponent;
    private final String logSubject;
    private final Poster poster;
    private final AiSettingsSource settingsSource;
    private final TagCanceller tagCanceller;
    /** Guards coordinated updates to {@link #activeTag} and {@link #aiSignal}. */
    private final Object stateLock = new Object();
    /** Retires earlier runs of this lane: only the newest sequence may publish. */
    private final AtomicLong laneSequence = new AtomicLong();
    /** Call tag of the run currently allowed to publish; empty when the lane is idle. */
    private volatile String activeTag = "";
    /** Cancels the AI attempt in flight for this lane, if one was started. */
    private volatile AiSignal aiSignal;

    DerivedLaneRuntime(Context context, OkHttpClient http, LayerKind kind, String logTag,
                       String aiComponent, String logSubject, Poster poster,
                       AiSettingsSource settingsSource, TagCanceller tagCanceller) {
        this.context = context;
        this.http = http;
        this.kind = kind;
        this.logTag = logTag;
        this.aiComponent = aiComponent;
        this.logSubject = logSubject;
        this.poster = poster;
        this.settingsSource = settingsSource;
        this.tagCanceller = tagCanceller;
    }

    AiSettings readSettings() {
        return settingsSource.create(context);
    }

    /** Claims a new run sequence and cancels any previous run's tagged HTTP and AI requests. */
    DerivedLayerRun beginAndRetire(LyricsDocument workerSnapshot) {
        final DerivedLayerRun run;
        final String retired;
        final AiSignal retiredSignal;
        synchronized (stateLock) {
            run = DerivedLayerRun.begin(context, kind, workerSnapshot, laneSequence);
            retired = activeTag;
            activeTag = run.tag;
            retiredSignal = aiSignal;
            aiSignal = null;
        }
        if (!retired.isEmpty()) tagCanceller.cancel(http, retired);
        if (retiredSignal != null) retiredSignal.abort("superseded");
        return run;
    }

    /** Retires the current run and aborts its in-flight HTTP and AI requests. */
    void cancelActive() {
        final String retired;
        final AiSignal retiredSignal;
        synchronized (stateLock) {
            laneSequence.incrementAndGet();
            retired = activeTag;
            activeTag = "";
            retiredSignal = aiSignal;
            aiSignal = null;
        }
        if (!retired.isEmpty()) tagCanceller.cancel(http, retired);
        if (retiredSignal != null) retiredSignal.abort("track_change");
    }

    /** Arms cancellation, live-state tracking, and diagnostics for an AI attempt. */
    AiAttempt beginAiAttempt(DerivedLayerRun run, String providerId, boolean allowProviderRequest) {
        AiSignal signal = new AiSignal();
        AiSignal replacedSignal = null;
        boolean accepted;
        synchronized (stateLock) {
            accepted = run != null && run.isNewest();
            if (accepted) {
                replacedSignal = aiSignal;
                aiSignal = signal;
                if (allowProviderRequest) {
                    AiRequestLiveState.begin(kind, run.canonicalDigest(), run.tag);
                }
            }
        }
        if (!accepted) {
            signal.abort("superseded");
            return new AiAttempt(signal, null);
        }
        if (replacedSignal != null) replacedSignal.abort("superseded");
        if (allowProviderRequest) {
            Diagnostics.event(aiComponent, "request_started",
                    Diagnostics.context("provider", providerId));
        }
        AiRunMonitor monitor = allowProviderRequest
                ? new AiLiveMonitor(kind, run.canonicalDigest(), run.tag)
                : null;
        return new AiAttempt(signal, monitor);
    }

    /** Records a terminal AI run outcome (failed, completed, or reused) and returns its failure. */
    LayerFailure settleAiOutcome(DerivedLayerRun run, AiRunOutcome outcome) {
        if (outcome == null) return LayerFailure.NONE;
        if (outcome.kind == AiRunOutcome.Kind.FAILED) {
            AiRequestLiveState.fail(kind, run.canonicalDigest(), run.tag,
                    outcome.failureToken, outcome.failure.httpStatus, outcome.failureDetail);
            recordAiOutcome("request_failed", "failed",
                    outcome.failureToken, outcome.failure.httpStatus);
            XpLog.log(logTag + " " + logSubject + " outcome=failed token="
                    + outcome.failureToken + " status=" + outcome.failure.httpStatus
                    + " rule=" + outcome.failureDetail);
            return outcome.failure;
        }
        if (outcome.kind == AiRunOutcome.Kind.COMPLETED
                || outcome.kind == AiRunOutcome.Kind.REUSED) {
            String result = outcome.kind.name().toLowerCase(Locale.ROOT);
            recordAiOutcome("request_settled", result, "", 0);
            XpLog.log(logTag + " " + logSubject + " outcome=" + result
                    + " durable=" + outcome.durable);
        }
        return LayerFailure.NONE;
    }

    /** Records an expected AI cancellation (e.g., track change). */
    void onAiCancelled(DerivedLayerRun run) {
        AiRequestLiveState.cancel(kind, run.canonicalDigest(), run.tag);
        recordAiOutcome("request_settled", "cancelled", "", 0);
    }

    /** Records an unexpected runtime failure during an AI attempt and returns its LayerFailure. */
    LayerFailure onAiRuntimeFailure(DerivedLayerRun run, Throwable failure) {
        XpLog.log(logTag + " " + logSubject + " failed: "
                + AiRuntimeFailureLog.describe(failure));
        AiRequestLiveState.fail(kind, run.canonicalDigest(), run.tag,
                "runtime_unavailable", 0, failure.getClass().getSimpleName());
        recordAiOutcome("request_failed", "failed", "runtime_unavailable", 0);
        return LayerFailure.ai(LayerFailure.Reason.UNAVAILABLE, "runtime_unavailable", 0);
    }

    void completeAiLiveState(DerivedLayerRun run) {
        AiRequestLiveState.complete(kind, run.canonicalDigest(), run.tag);
    }

    void cancelAiLiveState(DerivedLayerRun run) {
        AiRequestLiveState.cancel(kind, run.canonicalDigest(), run.tag);
    }

    /**
     * One allowlisted diagnostic event for the AI side of this lane.
     * Only context keys already on the capture filter are used — {@code provider}, {@code result},
     * {@code reason}, and {@code status} — so nothing here can silently drop.
     */
    private void recordAiOutcome(String operation, String result, String reason, int httpStatus) {
        Diagnostics.event(aiComponent, operation, Diagnostics.context(
                "provider", settingsSource.create(context).providerId(),
                "result", result,
                "reason", LyricUtils.safe(reason),
                "status", httpStatus > 0 ? String.valueOf(httpStatus) : ""));
    }

    void post(DerivedLayerRun run, String id, int generation, LyricsDocument snapshot,
              LyricsSecondaryProcessor.CurrentGuard guard, Runnable action) {
        poster.post(() -> {
            if (!run.accepts(guard, id, generation, snapshot)) return;
            action.run();
        });
    }

    void postRaw(Runnable action) {
        poster.post(action);
    }

    static boolean isCurrent(LyricsSecondaryProcessor.CurrentGuard guard, String id,
                             int generation, LyricsDocument snapshot) {
        return guard == null || guard.isCurrent(id, generation, snapshot);
    }
}
