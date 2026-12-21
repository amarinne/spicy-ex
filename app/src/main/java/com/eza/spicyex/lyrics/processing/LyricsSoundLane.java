package com.eza.spicyex.lyrics.processing;

import com.eza.spicyex.lyrics.language.LyricsLocalRomanizer;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.lyrics.language.SoundWithholdPolicy;
import com.eza.spicyex.lyrics.SpicyTextDetection;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import com.eza.spicyex.lyrics.ai.AiCancelledException;
import com.eza.spicyex.lyrics.ai.AiContract;
import com.eza.spicyex.lyrics.ai.AiSettings;
import com.eza.spicyex.lyrics.ai.AiSoundOverlay;
import com.eza.spicyex.lyrics.ai.AiSoundRun;
import com.eza.spicyex.lyrics.ai.AiRows;
import com.eza.spicyex.lyrics.language.ReadingPlanFactory;
import com.eza.spicyex.lyrics.session.CanonicalRow;
import com.eza.spicyex.lyrics.session.LayerAuthority;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerProvenance;
import com.eza.spicyex.lyrics.session.LyricPipelineMetrics;
import com.eza.spicyex.lyrics.session.SoundArtifact;
import com.eza.spicyex.lyrics.session.SoundEntry;

import com.eza.spicyex.xposed.platform.XpLog;
import okhttp3.OkHttpClient;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;

/**
 * The Sound lane: deterministic on-device readings, with an optional network romanization fallback.
 *
 * <p>Owns its own executors, run bookkeeping, and completion. It starts from the canonical base and
 * never waits for Meaning: its network fan-out completes through a counter, so the lane executor is
 * never parked on I/O and translation work is free to run in parallel.
 */
public final class LyricsSoundLane {
    private static final String TAG = "[SpotifyPlusSoundLane]";
    /** Diagnostic-capture component for the AI side of this lane. */
    private static final String AI_COMPONENT = "ai_sound";

    private final Context context;
    private final OkHttpClient http;
    private final ExecutorService laneExecutor;
    private final ExecutorService networkWorkers;
    /** AI gap-filling runs here, never on a reading thread. */
    private final ExecutorService aiExecutor;
    /** Elapsed-realtime source for run metrics; injectable so JVM tests control time. */
    private final LongSupplier clock;
    private final int processingVersion;
    private final DerivedLaneRuntime runtime;

    public LyricsSoundLane(Context context, OkHttpClient http, ExecutorService laneExecutor,
                           ExecutorService networkWorkers, ExecutorService aiExecutor,
                           Handler handler, int processingVersion) {
        this(context, http, laneExecutor, networkWorkers, aiExecutor, processingVersion,
                handler == null ? null : handler::post, SystemClock::elapsedRealtime, AiSettings::new);
    }

    /**
     * Test seam: an explicit surface dispatcher and clock, so a JVM test can publish callbacks
     * without a Looper and read deterministic durations, plus a configuration source so a JVM test
     * can offer a credential the Android Keystore cannot mint off-device. Production uses the
     * constructor above, which supplies the real Handler, {@link SystemClock}, and {@link AiSettings}.
     */
    LyricsSoundLane(Context context, OkHttpClient http, ExecutorService laneExecutor,
                    ExecutorService networkWorkers, ExecutorService aiExecutor, int processingVersion,
                    DerivedLaneRuntime.Poster poster, LongSupplier clock,
                    DerivedLaneRuntime.AiSettingsSource settingsSource) {
        this.context = context;
        this.http = http;
        this.laneExecutor = laneExecutor;
        this.networkWorkers = networkWorkers;
        this.aiExecutor = aiExecutor == null ? networkWorkers : aiExecutor;
        this.clock = clock;
        this.processingVersion = processingVersion;
        this.runtime = new DerivedLaneRuntime(context, http, LayerKind.SOUND, TAG, AI_COMPONENT,
                "ai reading", poster, settingsSource, GoogleEnhancer::cancelTagged);
    }

    /**
     * @param showRomanization whether the Sound layer is selected at all
     * @return true when a run was started; false when the layer had nothing to do
     */
    public boolean start(
            String id,
            int generation,
            LyricsDocument snapshot,
            boolean showRomanization,
            RomanizationOptions opts,
            SoundArtifact displayedSound,
            String effectiveSourceLang,
            boolean explicitAiRequest,
            LyricsSecondaryProcessor.CurrentGuard currentGuard,
            LyricsSecondaryProcessor.Callback callback
    ) {
        if (snapshot == null || snapshot.lines.isEmpty()) return false;
        final boolean wanted = snapshot.romanizationPending && showRomanization;
        LyricsDocument workerSnapshot = LyricsDocument.copyOf(snapshot);
        if (workerSnapshot == null || workerSnapshot.lines.isEmpty()) return false;
        String fullText = LyricsDocumentProcessor.collectText(workerSnapshot);
        if (workerSnapshot.detectedScripts.isEmpty()) {
            workerSnapshot.detectedScripts.addAll(
                    SpicyTextDetection.detectPresentScripts(fullText, workerSnapshot.language, ""));
        }

        List<Integer> localWork = new ArrayList<>();
        List<Integer> networkWork = new ArrayList<>();
        if (wanted) {
            String chineseMode = opts.chineseMode
                    + (opts.chineseOutputStyle == com.eza.spicyex.lyrics.language.ChineseOutputStyle.EZA ? "-eza" : "");
            for (int i = 0, n = workerSnapshot.lines.size(); i < n; i++) {
                LyricsLine line = workerSnapshot.lines.get(i);
                if (line == null || isBlank(line.text) || line.interlude) continue;
                // An Off row is withheld from every Sound tier: the local engine would
                // deliberately produce nothing, so the Google and AI fallbacks must not treat
                // that intentional absence as a gap to fill.
                if (SoundWithholdPolicy.withholdRow(opts, line.text, line.detection,
                        workerSnapshot.language)) continue;
                if (LyricsLocalRomanizer.shouldLocalRomanize(
                        showRomanization, chineseMode, workerSnapshot, line, fullText)) {
                    localWork.add(i);
                }
                if (LyricsLocalRomanizer.shouldGoogleRomanize(showRomanization, line)) {
                    networkWork.add(i);
                }
            }
        }

        final DerivedLayerRun run = runtime.beginAndRetire(workerSnapshot);

        // F7: every row the lane sets out to read. The final artifact is partial unless all of
        // these have an entry, so a failed batch cannot persist as complete and clear future
        // romanization work.
        final Set<String> requiredRowIds = requiredRowIdsOf(run, localWork, networkWork);

        if (localWork.isEmpty() && networkWork.isEmpty()) {
            AiSettings settings = runtime.readSettings();
            boolean aiConfigured = settings.soundLayerEnabled() && settings.isConfigured();
            if (aiConfigured) {
                startAiGapFill(run, id, generation, snapshot, displayedSound, displayedSound, settings,
                        explicitAiRequest, explicitAiRequest || settings.pronunciationAutomatic(), currentGuard, callback,
                        requiredRowIds, opts);
                return true;
            }
            runtime.post(run, id, generation, snapshot, currentGuard,
                    () -> callback.complete(LayerKind.SOUND, null, LayerFailure.NONE, "", 0));
            return false;
        }

        final long startedAtMs = clock.getAsLong();
        laneExecutor.execute(() -> {
            AtomicInteger changed = new AtomicInteger();
            Set<Integer> locallyRomanized = new HashSet<>();
            // The lane's output. It no longer writes to the document at all: the session holds the
            // artifact and publication composes from it.
            List<SoundEntry> entries = Collections.synchronizedList(new ArrayList<>());

            LyricsLocalRomanizer.RunCache runCache = new LyricsLocalRomanizer.RunCache();
            for (int index : localWork) {
                if (!run.accepts(currentGuard, id, generation, snapshot)) return;
                LyricsLine source = workerSnapshot.lines.get(index);
                LyricsLine line = LyricsLine.copyOf(source);
                String local = LyricsLocalRomanizer.romanizeLine(opts, workerSnapshot, line, fullText, runCache);
                if (!isBlank(local) && !local.equals(line.text)
                        && !SpicyTextDetection.hasRomanizableScript(local)) {
                    // A RenderPlan owns local Korean/Japanese/Chinese output. Keep the legacy
                    // line slot empty so the same reading cannot mount a duplicate row.
                    line.romanizedText = line.readingRenderPlan == null ? local : "";
                    LyricsLocalRomanizer.populateLocalSegmentRomanization(opts, workerSnapshot, line, fullText, runCache);
                    resolveReadingProjection(line);
                    addEntry(entries, run, index, line);
                    locallyRomanized.add(index);
                    changed.incrementAndGet();
                } else if (line.japaneseReading != source.japaneseReading
                        || !safe(line.chineseMode).equals(safe(source.chineseMode))) {
                    resolveReadingProjection(line);
                    addEntry(entries, run, index, line);
                }
            }

            boolean hasLocalOutput;
            synchronized (entries) {
                hasLocalOutput = !entries.isEmpty();
            }
            if (hasLocalOutput) {
                // Show what is ready before the slower network pass. The partial artifact goes with
                // it, so the session holds everything that is on screen.
                runtime.post(run, id, generation, snapshot, currentGuard,
                        () -> callback.rerender(LayerKind.SOUND, artifactOf(run, entries, true),
                                "Local romanization ready"));
            }

            if (networkWork.isEmpty()) {
                finish(run, id, generation, snapshot, currentGuard, callback, entries,
                        changed.get(), startedAtMs, explicitAiRequest, requiredRowIds, opts);
                return;
            }
            runNetworkPass(run, id, generation, snapshot, workerSnapshot, showRomanization,
                    effectiveSourceLang, networkWork, locallyRomanized, changed, currentGuard,
                    callback, entries, startedAtMs, explicitAiRequest, requiredRowIds, opts);
        });
        return true;
    }

    /** A batch request's size: 60 lines of Cyrillic (2.6k characters, an 11k URL once encoded)
     *  were checked against the live endpoint and came back whole. */
    private static final int ROMANIZE_BATCH_MAX_LINES = 100;
    private static final int ROMANIZE_BATCH_MAX_CHARS = 3000;

    /**
     * Reading fallback over the network, in as few requests as the song allows: the lines that
     * still need a reading are grouped by source language and each group goes to Google as one
     * batch (split only if it is very long) - one request for a typical song, where it used to be
     * one per line. Batches run on the lane's own workers; completion is counted, never awaited,
     * so the lane executor stays free and the Meaning lane is unaffected either way.
     */
    private void runNetworkPass(
            DerivedLayerRun run,
            String id, int generation, LyricsDocument snapshot, LyricsDocument workerSnapshot,
            boolean showRomanization, String effectiveSourceLang, List<Integer> networkWork,
            Set<Integer> locallyRomanized, AtomicInteger changed,
            LyricsSecondaryProcessor.CurrentGuard currentGuard,
            LyricsSecondaryProcessor.Callback callback, List<SoundEntry> entries,
            long startedAtMs, boolean explicitAiRequest, Set<String> requiredRowIds,
            RomanizationOptions opts
    ) {
        java.util.Map<String, List<GoogleEnhancer.BatchLine>> byLanguage = new java.util.LinkedHashMap<>();
        for (int index : networkWork) {
            if (index < 0 || index >= workerSnapshot.lines.size()) continue;
            LyricsLine line = workerSnapshot.lines.get(index);
            if (locallyRomanized.contains(index)
                    || !LyricsLocalRomanizer.shouldGoogleRomanize(showRomanization, line)) continue;
            String language = line.detection != null && line.detection.hasLanguage()
                    ? line.detection.language : effectiveSourceLang;
            byLanguage.computeIfAbsent(safe(language), key -> new ArrayList<>())
                    .add(new GoogleEnhancer.BatchLine(index, line.text));
        }
        final List<String> languages = new ArrayList<>();
        final List<List<GoogleEnhancer.BatchLine>> batches = new ArrayList<>();
        for (java.util.Map.Entry<String, List<GoogleEnhancer.BatchLine>> group : byLanguage.entrySet()) {
            for (List<GoogleEnhancer.BatchLine> batch : GoogleEnhancer.chunk(group.getValue(),
                    ROMANIZE_BATCH_MAX_LINES, ROMANIZE_BATCH_MAX_CHARS)) {
                languages.add(group.getKey());
                batches.add(batch);
            }
        }
        if (batches.isEmpty()) {
            finish(run, id, generation, snapshot, currentGuard, callback, entries,
                    changed.get(), startedAtMs, explicitAiRequest, requiredRowIds, opts);
            return;
        }
        final AtomicInteger remaining = new AtomicInteger(batches.size());
        final AtomicInteger done = new AtomicInteger();
        final int total = batches.size();
        for (int b = 0; b < batches.size(); b++) {
            final String language = languages.get(b);
            final List<GoogleEnhancer.BatchLine> batch = batches.get(b);
            networkWorkers.execute(() -> {
                try {
                    if (!run.isNewest() || !DerivedLaneRuntime.isCurrent(currentGuard, id, generation, snapshot)) return;
                    LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.SOUND_PROVIDER_CALL);
                    java.util.Map<Integer, String> romanized = GoogleEnhancer.romanizeBatch(context, http,
                            processingVersion, id, language, batch, run.tag);
                    for (GoogleEnhancer.BatchLine item : batch) {
                        String value = romanized.get(item.index);
                        LyricsLine line = workerSnapshot.lines.get(item.index);
                        if (isBlank(value) || value.equals(line.text)
                                || SpicyTextDetection.hasRomanizableScript(value)) {
                            continue;
                        }
                        CanonicalRow row = run.base.rowAt(item.index);
                        if (row != null) {
                            entries.add(SoundEntry.line(row.rowId, value, safe(line.chineseMode)));
                        }
                        changed.incrementAndGet();
                    }
                } catch (Throwable t) {
                    XpLog.log(TAG + " reading fallback batch failed: " + t.getClass().getSimpleName());
                } finally {
                    int processed = done.incrementAndGet();
                    if (total > 1) {
                        runtime.post(run, id, generation, snapshot, currentGuard,
                                () -> callback.progress("Network romanization... " + processed + "/" + total));
                    }
                    if (remaining.decrementAndGet() == 0) {
                        finish(run, id, generation, snapshot, currentGuard, callback, entries,
                                changed.get(), startedAtMs, explicitAiRequest, requiredRowIds,
                                opts);
                    }
                }
            });
        }
    }

    /**
     * Settles the line's reading projection before it is read twice.
     *
     * <p>A line without a plan gets a synthesized line-level one, and a plan owns the displayed
     * text so the legacy string is cleared beside it. Doing this on the line — rather than inside
     * the patch on its way to the document — means the patch and the artifact describe the same
     * projection instead of each deriving their own.
     */
    private static void resolveReadingProjection(LyricsLine line) {
        if (line == null || line.readingRenderPlan != null) return;
        line.readingRenderPlan = ReadingPlanFactory.lineFallback(
                line, safe(line.romanizedText), "local");
        if (line.readingRenderPlan != null) line.romanizedText = "";
    }

    /** Records one row's reading projection as the lane produces it. */
    private static void addEntry(List<SoundEntry> entries, DerivedLayerRun run, int index,
                                 LyricsLine line) {
        CanonicalRow row = run.base.rowAt(index);
        if (row == null) return;
        SoundEntry entry = SoundEntry.fromLine(row, line);
        if (entry != null) entries.add(entry);
    }

    /**
     * True when the user's Korean reading mode is Off. A null options bundle reads as the
     * shipped default, which romanizes, so only an explicit Off withholds rows.
     */
    /**
     * F7: the lane's required rows, addressed by stable canonical ID. Compared against the
     * produced entries at every settlement, so missing or failed coverage persists as
     * partial and a later visit with a working provider still fills it.
     */
    static Set<String> requiredRowIdsOf(DerivedLayerRun run, List<Integer> first,
                                      List<Integer> second) {
        Set<String> ids = new HashSet<>();
        if (run == null || run.base == null) return ids;
        java.util.List<List<Integer>> lists = new ArrayList<>(2);
        lists.add(first);
        lists.add(second);
        for (List<Integer> list : lists) {
            if (list == null) continue;
            for (Integer index : list) {
                if (index == null) continue;
                CanonicalRow row = run.base.rowAt(index);
                if (row != null && row.rowId != null && !row.rowId.isEmpty()) {
                    ids.add(row.rowId);
                }
            }
        }
        return ids;
    }

    /** True unless every required row has an entry. Empty requirements are never partial. */
    static boolean isPartialCoverage(List<SoundEntry> entries, Set<String> requiredRowIds) {
        if (requiredRowIds == null || requiredRowIds.isEmpty()) return false;
        List<SoundEntry> snapshot;
        if (entries == null) {
            snapshot = Collections.emptyList();
        } else {
            synchronized (entries) {
                snapshot = new ArrayList<>(entries);
            }
        }
        if (snapshot.isEmpty()) return true;
        Set<String> covered = new HashSet<>();
        for (SoundEntry entry : snapshot) {
            if (entry != null && entry.rowId != null && !entry.rowId.isEmpty()) {
                covered.add(entry.rowId);
            }
        }
        return !covered.containsAll(requiredRowIds);
    }

    /**
     * The artifact for what the lane has produced so far.
     *
     * <p>Built from entries collected during processing rather than read back off the document, so
     * the artifact is the lane's own output rather than an observation of what it wrote somewhere.
     */
    private static SoundArtifact artifactOf(DerivedLayerRun run, List<SoundEntry> entries,
                                            boolean partial) {
        List<SoundEntry> snapshot;
        synchronized (entries) {
            if (entries.isEmpty()) return null;
            snapshot = new ArrayList<>(entries);
        }
        return new SoundArtifact(run.canonicalDigest(), run.configId(),
                new LayerProvenance(LayerAuthority.DETERMINISTIC, "local-romanizer", run.configId(),
                        System.currentTimeMillis()),
                snapshot, partial);
    }

    private void finish(DerivedLayerRun run, String id, int generation, LyricsDocument snapshot,
                        LyricsSecondaryProcessor.CurrentGuard currentGuard,
                        LyricsSecondaryProcessor.Callback callback, List<SoundEntry> entries,
                        int changed, long startedAtMs, boolean explicitAiRequest,
                        Set<String> requiredRowIds, RomanizationOptions opts) {
        if (!run.isNewest()) return;
        LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.SOUND_PROCESSED);
        LyricPipelineMetrics.record(LyricPipelineMetrics.Timing.SOUND_PROCESSING,
                clock.getAsLong() - startedAtMs);
        final SoundArtifact local = artifactOf(run, entries,
                isPartialCoverage(entries, requiredRowIds));
        AiSettings settings = runtime.readSettings();
        boolean aiConfigured = settings.soundLayerEnabled() && settings.isConfigured();
        if (!aiConfigured) {
            runtime.post(run, id, generation, snapshot, currentGuard,
                    () -> callback.complete(LayerKind.SOUND, local, LayerFailure.NONE,
                            "Enhanced " + changed + " reading fields", changed));
            return;
        }
        // Keep deterministic/Google output visible while the model fills only its gaps. The final
        // completion below clears the processing state whether AI succeeds, reuses, or declines.
        if (local != null && !local.isEmpty()) {
            runtime.post(run, id, generation, snapshot, currentGuard,
                    () -> callback.rerender(LayerKind.SOUND, local,
                            "Reading baseline ready"));
        }
        startAiGapFill(run, id, generation, snapshot, local, local, settings,
                explicitAiRequest, explicitAiRequest || settings.pronunciationAutomatic(), currentGuard, callback,
                requiredRowIds, opts);
    }

    /**
     * Fills whatever the engines could not read, and publishes again when it lands.
     *
     * <p>A second publication rather than a delayed first one: the deterministic reading is already
     * correct for the rows it covers, and holding it back so an uncovered row can be filled would
     * make every song with one gap feel as slow as a model call.
     */
    private void startAiGapFill(final DerivedLayerRun run, final String id, final int generation,
                                final LyricsDocument snapshot, final SoundArtifact baseline,
                                final SoundArtifact fallback,
                                final AiSettings settings, final boolean explicitAiRequest, final boolean allowProviderRequest,
                                final LyricsSecondaryProcessor.CurrentGuard currentGuard,
                                final LyricsSecondaryProcessor.Callback callback,
                                final Set<String> requiredRowIds, final RomanizationOptions opts) {
        if (!run.isNewest()) return;
        final String orthography = AiContract.ORTHOGRAPHY_LATIN;
        // Use the same coverage policy before creating a paid-attempt state or scheduling AI.
        if (!AiRows.hasWork(AiRows.forSound(run.base, snapshot, baseline, orthography,
                settings.soundUsesBaseline(), opts))) {
            runtime.post(run, id, generation, snapshot, currentGuard,
                    () -> callback.complete(LayerKind.SOUND, fallback, LayerFailure.NONE,
                            "Reading complete", 0));
            return;
        }
        final DerivedLaneRuntime.AiAttempt attempt =
                runtime.beginAiAttempt(run, settings.providerId(), allowProviderRequest);
        if (attempt.signal.isAborted()) return;
        try {
            aiExecutor.execute(() -> {
                AiSoundRun.Result result;
                LayerFailure aiFailure = LayerFailure.NONE;
                try {
                    if (!run.accepts(currentGuard, id, generation, snapshot)) {
                        runtime.cancelAiLiveState(run);
                        return;
                    }
                result = AiSoundRun.run(context, settings, run.base, snapshot, baseline,
                        orthography, settings.soundUsesBaseline(), allowProviderRequest, attempt.signal,
                        attempt.monitor, opts, explicitAiRequest,
                        partial -> runtime.post(run, id, generation, snapshot, currentGuard, () -> {
                            List<SoundEntry> partialComposed = AiSoundOverlay.compose(
                                    fallback == null ? null : entriesOf(fallback),
                                    entriesOf(partial));
                            SoundArtifact overlay = new SoundArtifact(run.canonicalDigest(),
                                    partial.configId, partial.provenance, partialComposed, true);
                            callback.rerender(LayerKind.SOUND, overlay, "AI reading arriving");
                        }));
                aiFailure = runtime.settleAiOutcome(run, result == null ? null : result.outcome);
            } catch (AiCancelledException cancelled) {
                runtime.onAiCancelled(run);
                return;
            } catch (Throwable failure) {
                result = null;
                aiFailure = runtime.onAiRuntimeFailure(run, failure);
            }
            runtime.completeAiLiveState(run);
            if (result == null || !result.hasArtifact()) {
                final LayerFailure finalFailure = aiFailure;
                runtime.post(run, id, generation, snapshot, currentGuard,
                        () -> callback.complete(LayerKind.SOUND, fallback, finalFailure,
                                "AI reading unavailable", 0));
                return;
            }
            // Composed here rather than published alone: the overlay covers gaps only, and the
            // rows the engines read must arrive in the same artifact that replaces theirs.
            // Partiality is recomputed against the run's required rows, so gaps the model
            // left behind stay retryable instead of persisting as complete.
            final List<SoundEntry> composedEntries = AiSoundOverlay.compose(
                    fallback == null ? null : entriesOf(fallback),
                    entriesOf(result.artifact));
            final SoundArtifact composed = new SoundArtifact(run.canonicalDigest(),
                    run.configId(), result.artifact.provenance, composedEntries,
                    isPartialCoverage(composedEntries, requiredRowIds));
            final int filled = result.artifact.size();
            runtime.post(run, id, generation, snapshot, currentGuard,
                    () -> callback.complete(LayerKind.SOUND, composed, LayerFailure.NONE,
                            "AI read " + filled + " lines", filled));
            });
        } catch (RuntimeException notDispatched) {
            runtime.cancelAiLiveState(run);
            throw notDispatched;
        }
    }

    private static List<SoundEntry> entriesOf(SoundArtifact artifact) {
        List<SoundEntry> out = new ArrayList<>();
        if (artifact == null) return out;
        for (String rowId : artifact.rowIds()) {
            SoundEntry entry = artifact.sound(rowId);
            if (entry != null) out.add(entry);
        }
        return out;
    }

    /** Re-runs on-device readings only, e.g. after a romanization mode cycle. */
    public void reprocessLocal(
            LyricsDocument snapshot,
            boolean showRomanization,
            RomanizationOptions opts,
            String reason,
            LyricsSecondaryProcessor.CurrentGuard currentGuard,
            LyricsSecondaryProcessor.LocalCallback callback
    ) {
        if (snapshot == null || snapshot.lines.isEmpty()) return;
        LyricsDocument workerSnapshot = LyricsDocument.copyOf(snapshot);
        if (workerSnapshot == null || workerSnapshot.lines.isEmpty()) return;
        String fullText = LyricsDocumentProcessor.collectText(workerSnapshot);
        if (workerSnapshot.detectedScripts.isEmpty()) {
            workerSnapshot.detectedScripts.addAll(
                    SpicyTextDetection.detectPresentScripts(fullText, workerSnapshot.language, ""));
        }
        // A rapid mode cycle must not let an earlier pass land after a later one.
        final DerivedLayerRun run = runtime.beginAndRetire(workerSnapshot);
        laneExecutor.execute(() -> {
            AtomicInteger changed = new AtomicInteger();
            LyricsProcessingPatch patch = new LyricsProcessingPatch();
            try {
                if (showRomanization) {
                    LyricsLocalRomanizer.RunCache runCache = new LyricsLocalRomanizer.RunCache();
                    for (int index = 0; index < workerSnapshot.lines.size(); index++) {
                        LyricsLine source = workerSnapshot.lines.get(index);
                        if (source == null || isBlank(source.text) || source.interlude
                                || !SpicyTextDetection.hasRomanizableScript(source.text)) continue;
                        LyricsLine line = LyricsLine.copyOf(source);
                        String before = line.readingRenderPlan != null
                                ? safe(line.readingRenderPlan.joinedDisplayText)
                                : safe(line.romanizedText);
                        LyricsLocalRomanizer.clearSegmentRomanization(line);
                        if (SoundWithholdPolicy.withholdRow(opts, line.text, line.detection,
                                workerSnapshot.language)) {
                            line.readingRenderPlan = null;
                            line.romanizedText = "";
                            line.chineseMode = "";
                        } else {
                            String local = LyricsLocalRomanizer.romanizeLine(opts, workerSnapshot, line, fullText, runCache);
                            if (!isBlank(local) && !local.equals(line.text)
                                    && !SpicyTextDetection.hasRomanizableScript(local)) {
                                line.romanizedText = line.readingRenderPlan == null ? local : "";
                            }
                            LyricsLocalRomanizer.populateLocalSegmentRomanization(opts, workerSnapshot, line, fullText, runCache);
                        }
                        String after = line.readingRenderPlan != null
                                ? safe(line.readingRenderPlan.joinedDisplayText)
                                : safe(line.romanizedText);
                        if (!before.equals(after)) changed.incrementAndGet();
                        patch.addLinePatch(LyricsProcessingPatch.soundLine(index, line));
                    }
                }
            } catch (Throwable t) {
                XpLog.log(TAG + " local mode reprocess failed: " + t.getClass().getSimpleName());
            }
            patch.changed = changed.get();
            runtime.postRaw(() -> {
                boolean current = run.isNewest()
                        && (currentGuard == null || currentGuard.isCurrent("", 0, snapshot));
                if (current) {
                    patch.applyTo(snapshot);
                    LyricsDocumentProcessor.saveSoundArtifact(context, snapshot, opts,
                            !snapshot.romanizationPending);
                }
                callback.complete(reason, changed.get(), current);
            });
        });
    }

    /**
     * Retires the current run and aborts its in-flight requests. Called on a track change, so a
     * skipped track stops costing requests instead of merely having its callbacks ignored.
     */
    public void cancelActive() {
        runtime.cancelActive();
    }
}
