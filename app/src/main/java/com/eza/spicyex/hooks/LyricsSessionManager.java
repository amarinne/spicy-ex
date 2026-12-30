package com.eza.spicyex.hooks;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.eza.spicyex.References;
import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.providers.LyricsFetchDiagnosticsState;
import com.eza.spicyex.lyrics.render.LyricsRenderConfig;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessingSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.CanonicalBaseAdoption;
import com.eza.spicyex.lyrics.catalog.CanonicalSourceCache;
import com.eza.spicyex.lyrics.ai.AIPaidArtifactCache;
import com.eza.spicyex.lyrics.session.DetectionArtifact;
import com.eza.spicyex.lyrics.processing.LyricsDetectionSession;
import com.eza.spicyex.lyrics.session.LyricsMemoryPressure;
import com.eza.spicyex.lyrics.cache.LyricsResponseCache;
import com.eza.spicyex.lyrics.cache.CacheClearKind;
import com.eza.spicyex.lyrics.cache.LyricCaches;
import com.eza.spicyex.lyrics.session.LyricPipelineMetrics;
import com.eza.spicyex.lyrics.session.DerivedLayerArtifact;
import com.eza.spicyex.lyrics.session.LayerAuthority;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerState;
import com.eza.spicyex.lyrics.session.LayerStatus;
import com.eza.spicyex.lyrics.session.LegacyDocumentComposer;
import com.eza.spicyex.lyrics.session.LyricSession;
import com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences;
import com.eza.spicyex.lyrics.session.MeaningArtifact;
import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.lyrics.catalog.AcquisitionPlanner;
import com.eza.spicyex.lyrics.catalog.AcquisitionScope;
import com.eza.spicyex.lyrics.catalog.CatalogAdapters;
import com.eza.spicyex.lyrics.catalog.CatalogDecisions;
import com.eza.spicyex.lyrics.catalog.CatalogPickerModel;
import com.eza.spicyex.lyrics.catalog.CatalogPolicy;
import com.eza.spicyex.lyrics.catalog.CatalogResolver;
import com.eza.spicyex.lyrics.CatalogSource;
import com.eza.spicyex.lyrics.catalog.CatalogState;
import com.eza.spicyex.lyrics.catalog.CatalogStore;
import com.eza.spicyex.lyrics.catalog.LyricsCatalog;
import com.eza.spicyex.lyrics.ai.AiRequestStartResult;
import com.eza.spicyex.lyrics.ai.AiHarnessEpoch;
import com.eza.spicyex.lyrics.ai.AiSettings;


import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Spotify-main-process owner for current-track lyric fetch and shared processing state. */
final class LyricsSessionManager {
    static final long POLL_MS = 200L;
    private static final long PREFETCH_POLL_MS = 1000L;
    static final long RETRY_MS = 5000L;

    /**
     * Settings baked into readings when a document is processed, not applied when it is drawn:
     * everything {@link LyricsDocumentProcessor#currentSoundConfigId} reads, plus the main switch.
     */
    static final java.util.Set<String> SOUND_SETTING_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            Settings.TRANSLITERATION_ENABLED.key, Settings.KOREAN_ROMANIZATION.key,
            Settings.CHINESE_MODE.key, Settings.CHINESE_TONES.key,
            Settings.CYRILLIC_MODE.key, Settings.CYRILLIC_KEEP_SIGNS.key,
            Settings.LAST_KOREAN_CYCLE_MODE.key, Settings.LAST_CHINESE_CYCLE_MODE.key,
            Settings.LAST_CYRILLIC_CYCLE_MODE.key,
            Settings.SOURCE_LANGUAGE_MODE.key, Settings.SOURCE_LANGUAGE.key));
    /** Lets quick mode cycling settle, and lets an open lyrics screen refresh the session first. */
    private static final long SOUND_SETTINGS_SETTLE_MS = 600L;

    interface Listener {
        void onSessionChanged(Snapshot snapshot);
        /** A null document withdraws the rendered base for this same track and generation. */
        void onDocumentChanged(Snapshot snapshot, LyricsDocument document);
    }

    interface SessionSubscription extends AutoCloseable {
        @Override void close();
    }

    interface PollingDemandLease extends AutoCloseable {
        @Override void close();
    }

    interface LyricsRequest extends AutoCloseable {
        @Override void close();
    }

    static final class Snapshot {
        final SpotifyTrack track;
        final String trackUri;
        final int generation;
        final String status;
        final String loadingStage;
        final boolean playing;
        final long positionMs;
        final long sampledAtMs;
        final double playbackRate;

        Snapshot(SpotifyTrack track, String trackUri, int generation, String status,
                 boolean playing, long positionMs, long sampledAtMs, double playbackRate) {
            this(track, trackUri, generation, status, "", playing, positionMs, sampledAtMs, playbackRate);
        }

        Snapshot(SpotifyTrack track, String trackUri, int generation, String status,
                 String loadingStage, boolean playing, long positionMs, long sampledAtMs,
                 double playbackRate) {
            this.track = track;
            this.trackUri = trackUri;
            this.generation = generation;
            this.status = status;
            this.loadingStage = loadingStage == null ? "" : loadingStage;
            this.playing = playing;
            this.positionMs = positionMs;
            this.sampledAtMs = sampledAtMs;
            this.playbackRate = playbackRate;
        }
    }

    private final NativeSpicyLyricsHook hook;
    private final LyricsFetchCoordinator fetchCoordinator;
    private final Context context;
    private final Handler handler;
    private final java.util.function.LongSupplier snapshotClock;
    private final List<SubscriptionRecord> subscriptions = new ArrayList<>();
    private final List<RequestRecord> requests = new ArrayList<>();
    private final LyricsSessionPolicy policy = new LyricsSessionPolicy();
    private final LyricsSecondaryProcessingSession secondaryProcessing;
    /** Session-owned detection: one run per canonical digest, shared by both render surfaces. */
    private final LyricsDetectionSession detectionSession;
    private final LyricsSessionManager foreground;
    private final SpotifyPlusConfig hostConfig;

    private PollingDemandLease prefetchDemand;
    private LyricsSessionManager upcoming;
    private String observedQueueUri = "";
    private long queueObservedAtMs;
    private long nextQueueSampleAtMs;
    private boolean queueHeadAttempted;
    private boolean preparingUpcoming;
    private String preparedInputs = "";
    private final EnumSet<LayerKind> joinedUpcomingLayers = EnumSet.noneOf(LayerKind.class);
    private final SharedPreferences.OnSharedPreferenceChangeListener settingListener =
            (store, key) -> {
                if (key == null || Settings.PREFETCH_NEXT_SONG.key.equals(key)) {
                    updatePrefetchDemand();
                }
                if (key == null || SOUND_SETTING_KEYS.contains(key)) scheduleSoundSettingsCheck();
            };

    private final Runnable soundSettingsCheck = this::refreshSoundForSettings;
    /** Reading settings the current track's newest Sound output was requested with. */
    private String soundInputs = "";

    private SpotifyTrack track;
    private String loadingUri = "";
    private LyricsDocument document;
    private String status = "idle";
    private String loadingStage = "";
    private long nextFetchAtMs;
    private long missingTrackSinceMs;
    private boolean started;
    /**
     * The session itself: canonical base, source identity, and per-layer state.
     *
     * <p>Authoritative for identity. {@link #document} remains the legacy projection consumers
     * still receive; the two are kept in step here, and collapsing them is the last Phase 5 step.
     */
    private LyricSession session;
    /**
     * The canonical document as adopted, before any lane wrote on it.
     *
     * <p>The composer needs something to project artifacts over, and {@link #document} is mutated
     * in place by the lanes. Keeping the pristine copy is also where this ends up: once publication
     * reads from the session, this is the base and the mutable document goes away.
     */
    private LyricsDocument canonicalSource;
    /** Candidate currently rendered; empty for a delivery the catalog could not store. */
    private String displayedCandidateId = "";
    /** Newest catalog view applied here; views read earlier on another IO thread are stale. */
    private long appliedViewSequence;
    /** Source policy the applied view was planned under; Save reconciles only on a change. */
    private CatalogPolicy loadedPolicy;
    /** This visit's next automatic fetch; null once the catalog plan settled the visit. */
    private AcquisitionPlanner.Plan pendingPlan;
    private AcquisitionScope lastAutomaticScope = AcquisitionScope.NONE;
    private long automaticAttemptId;
    private boolean replanning;
    /** Spotify native was already asked by this visit's primary fallback walk. */
    private volatile boolean localTried;
    private final java.util.Set<CatalogSource.SourceId> attemptedSources =
            java.util.EnumSet.noneOf(CatalogSource.SourceId.class);
    private int autoAttempts;
    /** Why the current visit shows no lyrics; answers new requests without another fetch. */
    private String noLyricsReason = "";
    /** Hard cap on automatic fetches per visit, whatever the stored outcomes say. */
    static final int MAX_AUTO_ATTEMPTS = CatalogSource.SourceId.values().length;
    private boolean importingLocalLyrics;
    private String canonicalLoadingUri = "";
    /** Last completed detection for the current base, for diagnostics and status. */
    private DetectionArtifact detectionArtifact;
    /**
     * True while the initial lane start is waiting on detection.
     *
     * <p>A refresh that arrives before detection lands starts its own layer. The completion then
     * attaches its rows and starts only the layers in neither state, never a second run.
     */
    private boolean awaitingDetection;
    /** Layers a user action already started while detection ran; its completion starts the rest. */
    private final EnumSet<LayerKind> startedBeforeDetection = EnumSet.noneOf(LayerKind.class);

    LyricsSessionManager(NativeSpicyLyricsHook hook, LyricsFetchCoordinator fetchCoordinator, Context context) {
        this(hook, fetchCoordinator, context, null);
    }

    private LyricsSessionManager(NativeSpicyLyricsHook hook, LyricsFetchCoordinator fetchCoordinator,
                                 Context context, LyricsSessionManager foreground) {
        this.hook = hook;
        this.foreground = foreground;
        this.fetchCoordinator = fetchCoordinator;
        this.handler = new Handler(Looper.getMainLooper());
        this.snapshotClock = SystemClock::elapsedRealtime;
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
        hostConfig = SpotifyPlusConfig.from(this.context);
        LyricsSecondaryProcessor processor = new LyricsSecondaryProcessor(
                this.context, NativeRuntime.HTTP, NativeRuntime.SOUND_PROCESSOR,
                NativeRuntime.SOUND_WORKERS, NativeRuntime.MEANING_WORKERS, NativeRuntime.AI_WORKERS, handler,
                NativeRuntime.GOOGLE_PROCESSING_VERSION);
        secondaryProcessing = new LyricsSecondaryProcessingSession(
                this.context, hostConfig, processor, NativeRuntime.GOOGLE_PROCESSING_VERSION,
                foreground == null ? "[SpotifyPlusSession]" : "[SpotifyPlusPrefetch]");
        detectionSession = new LyricsDetectionSession(this.context, NativeRuntime.LYRICS_IO);
        if (foreground == null) LyricsMemoryPressure.addReclaimer(level -> detectionSession.trimMemory());
    }

    /** Injects runtime dependencies for JVM tests of session transitions and publication. */
    LyricsSessionManager(Context context, Handler handler,
                         LyricsSecondaryProcessingSession secondaryProcessing,
                         LyricsDetectionSession detectionSession,
                         java.util.function.LongSupplier snapshotClock) {
        this.hook = null;
        this.foreground = null;
        this.hostConfig = null;
        this.fetchCoordinator = null;
        this.context = context;
        this.handler = handler;
        this.secondaryProcessing = secondaryProcessing;
        this.detectionSession = detectionSession;
        this.snapshotClock = snapshotClock;
    }

    void start() {
        if (started) return;
        started = true;
        context.getSharedPreferences(SpotifyPlusConfig.PREFS_NAME, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(settingListener);
        updatePrefetchDemand();
        com.eza.spicyex.lyrics.catalog.SpicyOrgAccessState.addListener(() -> handler.post(() -> {
            if (orgAccessBlocked(document)) {
                retireDisplayedBase(true, policy.generation(), "org-access-terminated");
            }
            loadedPolicy = null;
            reconcileSources();
        }));
        // Native-first: a hook capture for the current track publishes without waiting for a
        // poll or a fetch retry window. Stale-track captures stay in the native memory cache;
        // generation and adoption guards below drop them from the screen.
        try {
            fetchCoordinator.nativeLyricsSource().addNativeListener(nativeCaptureListener);
        } catch (Throwable ignored) {
        }
    }

    private final NativeLyricsSource.NativeListener nativeCaptureListener = this::postNativeCapture;

    private void postNativeCapture(String trackId, LyricsDocument captured) {
        try {
            handler.post(() -> acceptNativeCapture(trackId, captured));
        } catch (Throwable ignored) {
        }
    }

    /** Commits a native capture for the current track, then publishes the seat it produces. */
    private void acceptNativeCapture(String trackId, LyricsDocument captured) {
        SpotifyTrack current = track;
        if (current == null || captured == null || trackId == null || trackId.isEmpty()) return;
        String bare = CatalogSource.bareTrackId(current.uri);
        if (bare.isEmpty() || !bare.equals(trackId)) return;
        acceptProviderResult(current, policy.trackUri(), policy.generation(), captured, null);
    }

    SessionSubscription subscribe(Listener listener) {
        if (listener == null) return () -> {};
        SubscriptionRecord record = new SubscriptionRecord(listener);
        subscriptions.add(record);
        if (!policy.trackUri().isEmpty()) {
            Snapshot snapshot = snapshot();
            listener.onSessionChanged(snapshot);
            // A resumed surface is a new subscriber. Replay the same composed projection used by
            // normal publications; the mutable legacy document no longer carries lane artifacts.
            // Sending it raw drops AI/Google Meaning while deterministic/local Sound can survive,
            // which presents as translation disappearing after fullscreen exit.
            if (document != null) {
                listener.onDocumentChanged(snapshot, publishedProjection(document));
            }
        }
        return record;
    }

    PollingDemandLease acquirePollingDemand() {
        if (policy.acquirePollingDemand()) {
            handler.post(poll);
        } else if (prefetchDemand != null && policy.pollingDemandCount() == 2) {
            handler.removeCallbacks(poll);
            handler.post(poll);
        }
        return new DemandRecord();
    }

    LyricsRequest requestLyrics(SpotifyTrack requestedTrack,
                                NativeSpicyLyricsHook.LyricsResultCallback callback) {
        if (callback == null) return () -> {};
        if (requestedTrack == null || requestedTrack.uri == null || requestedTrack.uri.isEmpty()) {
            callback.onError("Missing Spotify track");
            return () -> {};
        }
        adoptTrack(requestedTrack);
        if (document != null) {
            LyricsDocument projection = publishedProjection(document);
            if (projection != null) {
                callback.onSuccess(projection);
                return () -> {};
            }
        }
        if ("no_lyrics".equals(status) && canonicalLoadingUri.isEmpty()
                && !policy.trackUri().equals(loadingUri)
                && (pendingPlan == null || !pendingPlan.fetches())) {
            // The visit already settled without lyrics; a new surface gets the same answer.
            callback.onError(noLyricsReason);
            return () -> {};
        }
        RequestRecord request = new RequestRecord(policy.generation(), callback);
        requests.add(request);
        maybeFetch();
        return request;
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!policy.hasPollingDemand()) return;
            try {
                Object playbackState = References.playerStateStrong;
                SpotifyTrack current = hook.getCurrentTrackSafely();
                if (current == null || current.uri == null || current.uri.isEmpty()) {
                    if (!policy.trackUri().isEmpty()) {
                        long now = SystemClock.elapsedRealtime();
                        if (missingTrackSinceMs == 0L) missingTrackSinceMs = now;
                        if (now - missingTrackSinceMs >= 1000L) clearCurrent();
                    }
                } else {
                    missingTrackSinceMs = 0L;
                    adoptTrack(current);
                    boolean playing = hook.isPlayerActuallyPlaying();
                    long position = hook.readBestMeasuredProgressMs(current, playing);
                    notifyState(pollSnapshot(current, playing, position,
                            hook.readEffectivePlaybackRate(playing)));
                    maybeFetch();
                    if (prefetchDemand != null && playbackState == References.playerStateStrong) {
                        updateUpcoming(playbackState, playing);
                    }
                }
            } catch (Throwable ignored) {
                // Spotify player internals are version-fragile. Keep session polling alive.
            } finally {
                if (policy.hasPollingDemand()) {
                    boolean onlyPrefetch = prefetchDemand != null && policy.pollingDemandCount() == 1;
                    handler.postDelayed(this, onlyPrefetch ? PREFETCH_POLL_MS : POLL_MS);
                }
            }
        }
    };

    private void updatePrefetchDemand() {
        if (hostConfig.get(Settings.PREFETCH_NEXT_SONG)) {
            if (prefetchDemand == null) prefetchDemand = acquirePollingDemand();
        } else if (prefetchDemand != null) {
            prefetchDemand.close();
            prefetchDemand = null;
            // Once playback has joined, the run belongs to the song already playing.
            if (joinedUpcomingLayers.isEmpty()) stopUpcoming(false);
            observedQueueUri = "";
            queueHeadAttempted = false;
        }
    }

    private void updateUpcoming(Object playbackState, boolean playing) {
        long now = snapshotClock.getAsLong();
        if (now < nextQueueSampleAtMs) return;
        nextQueueSampleAtMs = now + PREFETCH_POLL_MS;
        SpotifyTrack queueHead = References.nextQueuedTrack(playbackState);
        if (upcoming != null && policy.trackUri().equals(upcoming.policy.trackUri())) {
            // The queued song started. Let its normal catalog and detection pass confirm that
            // the input still matches before taking over the background lanes.
            if (!joinedUpcomingLayers.isEmpty() && !upcomingMismatch().isEmpty()) stopUpcoming(true);
            if (!isSettledForPrefetch()) return;
            stopUpcoming(false);
        }
        String nextUri = queueHead == null ? "" : queueHead.uri;
        if (!nextUri.equals(observedQueueUri)) {
            stopUpcoming(false);
            observedQueueUri = nextUri;
            queueHeadAttempted = false;
            queueObservedAtMs = now;
        }
        if (upcoming != null) {
            if (upcoming.inputsChanged()) {
                stopUpcoming(false);
            } else if (playing) {
                upcoming.prepareWhenSettled();
            }
            return;
        }
        if (!playing || queueHeadAttempted || nextUri.isEmpty() || nextUri.equals(policy.trackUri())
                || now - queueObservedAtMs < PREFETCH_POLL_MS || !isSettledForPrefetch()) return;
        queueHeadAttempted = true;
        upcoming = new LyricsSessionManager(hook, fetchCoordinator, context, this);
        upcoming.adoptTrack(queueHead);
        com.eza.spicyex.xposed.platform.XpLog.log("[SpotifyPlusPrefetch] started");
    }

    private boolean stillQueuedFor(LyricsSessionManager worker) {
        if (prefetchDemand == null || upcoming != worker) return false;
        String uri = worker.policy.trackUri();
        if (uri.equals(policy.trackUri())) return true;
        SpotifyTrack next = References.nextQueuedTrack(References.playerStateStrong);
        return next != null && uri.equals(next.uri);
    }

    private boolean isSettledForPrefetch() {
        return !policy.trackUri().isEmpty() && canonicalLoadingUri.isEmpty() && loadingUri.isEmpty()
                && !replanning && (pendingPlan == null || !pendingPlan.fetches()
                        || snapshotClock.getAsLong() < nextFetchAtMs)
                && !awaitingDetection && !hasRunningLayers();
    }

    private boolean hasRunningLayers() {
        return session != null && (session.sound.status == LayerStatus.PROCESSING
                || session.meaning.status == LayerStatus.PROCESSING);
    }

    private void prepareWhenSettled() {
        if (preparingUpcoming || document == null || !isSettledForPrefetch()
                || orgAccessBlocked(document)
                || com.eza.spicyex.lyrics.SpicyOrgPolicy.expires(document, System.currentTimeMillis())) {
            return;
        }
        preparingUpcoming = true;
        startDetection(track, document, policy.generation());
    }

    private boolean inputsChanged() {
        return (loadedPolicy != null && !loadedPolicy.equals(CatalogPolicy.read(context)))
                || (!preparedInputs.isEmpty() && document != null
                        && !preparedInputs.equals(preparationInputs(document)));
    }

    private String preparationInputs(LyricsDocument input) {
        AiSettings ai = new AiSettings(context);
        return LyricsDocumentProcessor.meaningConfigId(context) + "|"
                + LyricsDocumentProcessor.currentSoundConfigId(context, input) + "|"
                + renderConfig().transliterationEnabled + "|" + ai.replayFingerprint() + "|"
                + ai.translationAutomatic() + "|" + ai.pronunciationAutomatic();
    }

    private String upcomingMismatch() {
        if (upcoming == null || session == null || document == null || upcoming.session == null
                || upcoming.preparedInputs.isEmpty()) return "not-started";
        if (!policy.trackUri().equals(upcoming.policy.trackUri())) return "track";
        if (!session.base.digest.equals(upcoming.session.base.digest)) return "canonical";
        if (orgAccessBlocked(upcoming.document) || upcoming.inputsChanged()
                || !upcoming.preparedInputs.equals(preparationInputs(document))) return "settings";
        return "";
    }

    private EnumSet<LayerKind> joinUpcoming() {
        EnumSet<LayerKind> reused = EnumSet.noneOf(LayerKind.class);
        if (upcoming == null || !policy.trackUri().equals(upcoming.policy.trackUri())) return reused;
        String mismatch = upcomingMismatch();
        if (mismatch.isEmpty()) {
            for (LayerKind layer : LayerKind.values()) {
                LayerState pending = upcoming.session.layer(layer);
                if (!pending.failure.isFailure()
                        && (pending.status == LayerStatus.PROCESSING || pending.artifact != null)) {
                    session = session.withLayer(layer, pending);
                    reused.add(layer);
                    if (pending.status == LayerStatus.PROCESSING) joinedUpcomingLayers.add(layer);
                }
            }
            if (reused.contains(LayerKind.SOUND)) soundInputs = currentSoundInputs(document);
            if (!reused.isEmpty()) {
                // A lane we did not join still needs its original work flags for startup.
                boolean soundPending = document.romanizationPending;
                boolean meaningPending = document.translationPending;
                syncDocumentLayerFlags();
                if (!reused.contains(LayerKind.SOUND)) document.romanizationPending = soundPending;
                if (!reused.contains(LayerKind.MEANING)) document.translationPending = meaningPending;
                publishProcessed(document, policy.generation());
                com.eza.spicyex.xposed.platform.XpLog.log("[SpotifyPlusPrefetch] reused=" + reused
                        + " inFlight=" + joinedUpcomingLayers);
            }
        }
        if (reused.isEmpty()) {
            com.eza.spicyex.xposed.platform.XpLog.log("[SpotifyPlusPrefetch] use live pipeline reason="
                    + (mismatch.isEmpty() ? "no-usable-layers" : mismatch));
        }
        if (joinedUpcomingLayers.isEmpty()) stopUpcoming(false);
        return reused;
    }

    private void copyUpcomingUpdates(LyricsSessionManager source) {
        if (source != upcoming || joinedUpcomingLayers.isEmpty()) return;
        if (!upcomingMismatch().isEmpty()) {
            stopUpcoming(true);
            return;
        }
        for (LayerKind layer : EnumSet.copyOf(joinedUpcomingLayers)) {
            LayerState update = source.session.layer(layer);
            session = session.withLayer(layer, update);
            if (update.status != LayerStatus.PROCESSING) joinedUpcomingLayers.remove(layer);
        }
        syncDocumentLayerFlags();
        publishProcessed(document, policy.generation());
        if (joinedUpcomingLayers.isEmpty()) stopUpcoming(false);
    }

    private void yieldUpcomingToCurrent() {
        if (upcoming != null && !policy.trackUri().equals(upcoming.policy.trackUri())
                && (upcoming.preparedInputs.isEmpty() || upcoming.hasRunningLayers())) {
            stopUpcoming(false);
        }
    }

    private void retireUpcomingLayer(LayerKind layer) {
        if (upcoming == null) return;
        if (!policy.trackUri().equals(upcoming.policy.trackUri()) || joinedUpcomingLayers.isEmpty()) {
            stopUpcoming(false);
        } else if (joinedUpcomingLayers.remove(layer)) {
            upcoming.secondaryProcessing.cancelLayer(layer);
            if (joinedUpcomingLayers.isEmpty()) stopUpcoming(false);
        }
    }

    private void stopUpcoming(boolean restartJoined) {
        if (upcoming == null) return;
        LyricsSessionManager retired = upcoming;
        upcoming = null;
        retired.clearCurrent();
        EnumSet<LayerKind> restart = EnumSet.copyOf(joinedUpcomingLayers);
        joinedUpcomingLayers.clear();
        if (restartJoined && !restart.isEmpty() && document != null && session != null) {
            for (LayerKind layer : restart) {
                if (layer == LayerKind.SOUND) {
                    LyricsDocumentProcessor.resetSoundLayer(context, document);
                } else {
                    LyricsDocumentProcessor.resetMeaningLayer(context, document);
                }
                LayerState state = session.layer(layer);
                session = session.withLayer(layer, state.settled(null,
                        com.eza.spicyex.lyrics.session.LayerFailure.NONE));
            }
            startSharedProcessing(track, document, policy.generation(),
                    java.util.Collections.emptySet(), restart);
        }
    }

    String prefetchStatus() {
        SpotifyTrack next = References.nextQueuedTrack(References.playerStateStrong);
        String phase = upcoming == null ? "idle" : upcoming.awaitingDetection ? "detecting"
                : !upcoming.preparedInputs.isEmpty()
                        ? upcoming.hasRunningLayers() ? "processing" : "prepared"
                        : "no_lyrics".equals(upcoming.status) ? "unavailable" : "acquiring";
        return "prefetch_enabled=" + (prefetchDemand != null)
                + " next_uri=" + (next == null ? "-" : next.uri)
                + " prefetch_uri=" + (upcoming == null ? "-" : upcoming.policy.trackUri())
                + " prefetch_phase=" + phase + " prefetch_joined=" + joinedUpcomingLayers.size();
    }

    private void adoptTrack(SpotifyTrack next) {
        String uri = next == null || next.uri == null ? "" : next.uri;
        if (!policy.adoptTrack(uri)) {
            track = next;
            return;
        }
        if (foreground == null) {
            joinedUpcomingLayers.clear();
            if (upcoming != null && !uri.equals(upcoming.policy.trackUri())) stopUpcoming(false);
            observedQueueUri = "";
            queueHeadAttempted = false;
            nextQueueSampleAtMs = 0L;
        }
        preparingUpcoming = false;
        preparedInputs = "";
        track = next;
        loadingUri = "";
        document = null;
        canonicalSource = null;
        status = uri.isEmpty() ? "idle" : "loading";
        loadingStage = "";
        nextFetchAtMs = 0L;
        missingTrackSinceMs = 0L;
        session = null;
        displayedCandidateId = "";
        pendingPlan = null;
        replanning = false;
        localTried = false;
        attemptedSources.clear();
        lastAutomaticScope = AcquisitionScope.NONE;
        autoAttempts = 0;
        noLyricsReason = "";
        canonicalLoadingUri = "";
        detectionArtifact = null;
        awaitingDetection = false;
        startedBeforeDetection.clear();
        cancelRequests();
        // Abort the previous track's derived work rather than just ignoring its callbacks.
        secondaryProcessing.cancelActive();
        detectionSession.cancelActive();
        notifyState(snapshot());
        loadCanonicalBase(uri, policy.generation());
    }

    /**
     * Catalog-first entry point. The stored seat renders before any derived processing and without
     * a source request; the acquisition plan read from the same committed state then decides
     * whether any provider is asked during this visit.
     */
    private void loadCanonicalBase(String requestedUri, int requestedGeneration) {
        if (requestedUri.isEmpty() || requestedUri.equals(canonicalLoadingUri)) return;
        canonicalLoadingUri = requestedUri;
        final SpotifyTrack requestedTrack = track;
        final long startedAtMs = SystemClock.elapsedRealtime();
        NativeRuntime.LYRICS_IO.execute(() -> {
            LyricsCatalog.View view = null;
            try {
                view = LyricsCatalog.load(context, requestedTrack, true);
                finalizeSeat(view);
            } catch (Throwable t) {
                // An unreadable record must never strand the session: the fetch path still runs.
                view = null;
            }
            final LyricsCatalog.View loaded = view;
            handler.post(() -> acceptCatalogLoad(requestedTrack, requestedUri, requestedGeneration,
                    loaded, startedAtMs));
        });
    }

    /** Reproduces exactly what a fresh parse produces for a stored seat document. */
    private void finalizeSeat(LyricsCatalog.View view) {
        if (view == null || view.document == null) return;
        LyricsDocumentProcessor.finalizeParsedDocument(context, view.document,
                NativeRuntime.GOOGLE_PROCESSING_VERSION);
    }

    private void acceptCatalogLoad(SpotifyTrack requestedTrack, String requestedUri,
                                   int requestedGeneration, LyricsCatalog.View view,
                                   long startedAtMs) {
        if (!requestedUri.equals(canonicalLoadingUri)) return;
        canonicalLoadingUri = "";
        if (!policy.accepts(requestedGeneration, requestedUri)) {
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.STALE_RESULT_REJECTED);
            return;
        }
        if (view != null && !view.readable) {
            // A failed read is not an empty catalog: keep the current seat and use the same
            // no-snapshot fallback as an unreadable record, never an empty-state plan.
            view = null;
        }
        if (view != null && !applyView(view)) {
            // A delivery (a native capture, usually) committed and published while this load was
            // reading; plan from the newer state instead of this snapshot.
            replan();
            return;
        }
        if (view != null && view.document != null
                && publishSeat(requestedTrack, requestedUri, requestedGeneration, view.document,
                view.sourceRevision)) {
            if (foreground == null) LyricsFetchDiagnosticsState.recordCached(view.document);
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.CACHED_ORIGINAL_RENDER);
            LyricPipelineMetrics.record(LyricPipelineMetrics.Timing.CACHED_ORIGINAL_RENDER,
                    SystemClock.elapsedRealtime() - startedAtMs);
        }
        schedule(view, false);
        if (document == null && (pendingPlan == null || !pendingPlan.fetches())) {
            // Nothing stored renders and the plan asks nobody now: answer waiting surfaces.
            reportNoLyrics(requestedGeneration, view == null ? "Lyrics unavailable"
                    : settledReason(view.plan));
        }
        maybeFetch();
    }

    private void reportNoLyrics(int requestedGeneration, String reason) {
        status = "no_lyrics";
        noLyricsReason = reason == null ? "Lyrics unavailable" : reason;
        for (RequestRecord request : takeRequests(requestedGeneration)) {
            request.callback.onError(reason);
        }
        notifyState(snapshot());
    }

    private static String settledReason(AcquisitionPlanner.Plan plan) {
        if (plan != null && "all-sources-disabled".equals(plan.reason)) {
            return "All lyric sources disabled";
        }
        // "cached no-result" classifies as a durable miss, so surfaces stop re-asking.
        return "Lyrics unavailable (cached no-result)";
    }

    /**
     * Drops catalog views read before one already applied, and any view whose storage read failed.
     * An unreadable snapshot must not replace the session's policy or its published order.
     */
    private boolean applyView(LyricsCatalog.View view) {
        if (view == null || !view.readable || view.sequence < appliedViewSequence) return false;
        if (view.policy != null && !view.policy.hasCurrentOrgAccess(context)) {
            loadedPolicy = null;
            replan();
            return false;
        }
        appliedViewSequence = view.sequence;
        loadedPolicy = view.policy;
        return true;
    }

    /**
     * Arms this visit's next automatic fetch from a catalog plan. After an attempt, a source that
     * is still due waits the transient base delay, so an outcome no adapter recorded cannot loop.
     * Tracks without a catalog identity (episodes, local files) get one attempt; the repository
     * reports why they have no lyrics.
     */
    private void schedule(LyricsCatalog.View view, boolean afterAttempt) {
        long now = snapshotClock.getAsLong();
        if (view == null || !view.readable) {
            // No usable snapshot: use the designed owner-fallback walk instead of planning from
            // placeholder state, which would look like a durable catalog absence.
            pendingPlan = afterAttempt || localTried ? null
                    : AcquisitionPlanner.refreshAllInOrder(CatalogPolicy.read(context));
            nextFetchAtMs = now;
            return;
        }
        AcquisitionPlanner.Plan plan = AcquisitionPlanner.plan(view.state, view.policy,
                view.document == null ? null : view.resolution, System.currentTimeMillis(),
                !localTried, attemptedSources);
        if (plan.fetches()) {
            pendingPlan = plan;
            nextFetchAtMs = afterAttempt && plan.scope.equals(lastAutomaticScope)
                    ? now + AcquisitionPlanner.TRANSIENT_BASE_RETRY_MS : now;
        } else if (plan.retryAtMs > 0L) {
            // Nothing is due yet: re-plan from stored state once the earliest source is.
            pendingPlan = plan;
            nextFetchAtMs = now + Math.max(0L, plan.retryAtMs - System.currentTimeMillis());
        } else {
            pendingPlan = null;
        }
    }

    private void clearCurrent() {
        adoptTrack(null);
    }

    private void maybeFetch() {
        if (foreground != null && (preparingUpcoming || !foreground.stillQueuedFor(this))) return;
        if (orgAccessBlocked(document)
                || com.eza.spicyex.lyrics.SpicyOrgPolicy.expires(document, System.currentTimeMillis())) {
            retireDisplayedBase(true, policy.generation(), "spicy-org-expired");
            loadedPolicy = null;
            reconcileSources();
            return;
        }
        if (track == null || policy.trackUri().isEmpty()
                || policy.trackUri().equals(loadingUri)
                // The stored seat may still resolve; never race it to the network.
                || !canonicalLoadingUri.isEmpty()
                // The plan settled this visit: no source is due.
                || pendingPlan == null
                || SystemClock.elapsedRealtime() < nextFetchAtMs) return;
        if (!pendingPlan.fetches()) {
            replan();
            return;
        }
        if (autoAttempts >= MAX_AUTO_ATTEMPTS) {
            pendingPlan = null;
            if (document == null) reportNoLyrics(policy.generation(), "Lyrics unavailable (source attempts settled)");
            return;
        }
        if (foreground == null) yieldUpcomingToCurrent();
        final AcquisitionScope scope = pendingPlan.scope;
        final AcquisitionPlanner.Plan launched = pendingPlan;
        final SpotifyTrack requestedTrack = track;
        final String requestedUri = policy.trackUri();
        final int requestedGeneration = policy.generation();
        pendingPlan = null;
        autoAttempts++;
        final long attemptId = ++automaticAttemptId;
        lastAutomaticScope = scope;
        attemptedSources.addAll(scope.sources);
        if (scope.allows(CatalogSource.SourceId.SPOTIFY_NATIVE)) localTried = true;
        loadingUri = requestedUri;
        LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.SOURCE_FETCH_CALL);
        if (document == null) {
            status = "loading";
            notifyState(snapshot());
        }
        try {
            fetchAutomaticSources(requestedTrack, requestedUri, requestedGeneration, scope, attemptId);
        } catch (Throwable launchFailed) {
            // A fetch that never starts must not keep the fetch gate armed: that strands the
            // session on stale rows with every later maybeFetch declining to run.
            NativeSpicyLyricsHook.dbg("maybeFetch",
                    "fetch launch failed: " + launchFailed.getClass().getSimpleName());
            loadingUri = "";
            pendingPlan = launched;
            nextFetchAtMs = SystemClock.elapsedRealtime() + RETRY_MS;
        }
    }

    /** The planner dispatches one primary or supplemental source, then reads its outcome. */
    private void fetchAutomaticSources(SpotifyTrack requestedTrack, String requestedUri,
                                       int requestedGeneration, AcquisitionScope scope, long attemptId) {
        if (scope.sourceOrderMode) {
            fetchCoordinator.fetchLyrics(context, requestedTrack, requestedGeneration, scope,
                    foreground == null, automaticResult(requestedTrack, requestedUri, requestedGeneration, attemptId));
            return;
        }
        dispatchParallelAutomaticSources(scope.sources,
                (source, callback) -> fetchCoordinator.fetchCatalogSource(context, requestedTrack,
                        requestedGeneration, source, false, foreground == null, callback),
                new ParallelAutomaticSink() {
                    @Override public void onDocument(LyricsDocument doc) {
                        acceptProviderResult(requestedTrack, requestedUri, requestedGeneration,
                                doc, null, attemptId);
                    }

                    @Override public void onStage(String sourceName) {
                        handler.post(() -> acceptLoadingStage(requestedUri, requestedGeneration,
                                attemptId, sourceName));
                    }

                    @Override public void onAllFailed(String error) {
                        handler.post(() -> acceptError(requestedTrack, requestedUri,
                                requestedGeneration, error, attemptId));
                    }
                });
    }

    interface ParallelSourceLauncher {
        void launch(CatalogSource.SourceId source, NativeSpicyLyricsHook.LyricsResultCallback callback);
    }

    interface ParallelAutomaticSink {
        void onDocument(LyricsDocument document);
        void onStage(String sourceName);
        void onAllFailed(String error);
    }

    static void dispatchParallelAutomaticSources(
            java.util.Collection<CatalogSource.SourceId> sources,
            ParallelSourceLauncher launcher,
            ParallelAutomaticSink sink
    ) {
        if (sources == null || sources.isEmpty()) {
            sink.onAllFailed("no sources");
            return;
        }
        java.util.concurrent.atomic.AtomicInteger remaining =
                new java.util.concurrent.atomic.AtomicInteger(sources.size());
        java.util.concurrent.atomic.AtomicBoolean delivered =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        for (CatalogSource.SourceId source : sources) {
            java.util.concurrent.atomic.AtomicBoolean settled =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            NativeSpicyLyricsHook.LyricsResultCallback callback =
                    new NativeSpicyLyricsHook.LyricsResultCallback() {
                        @Override public void onSuccess(LyricsDocument document) {
                            if (document == null || document.lines.isEmpty()) {
                                onError("empty result");
                                return;
                            }
                            delivered.set(true);
                            sink.onDocument(document);
                            if (settled.compareAndSet(false, true)) {
                                remaining.decrementAndGet();
                            }
                        }

                        @Override public void onStage(String sourceName) {
                            sink.onStage(sourceName);
                        }

                        @Override public void onError(String error) {
                            if (settled.compareAndSet(false, true)
                                    && remaining.decrementAndGet() == 0
                                    && !delivered.get()) {
                                sink.onAllFailed(error);
                            }
                        }
                    };
            launcher.launch(source, callback);
        }
    }

    private NativeSpicyLyricsHook.LyricsResultCallback automaticResult(
            SpotifyTrack requestedTrack, String requestedUri, int requestedGeneration, long attemptId) {
        return new NativeSpicyLyricsHook.LyricsResultCallback() {
            @Override public void onSuccess(LyricsDocument result) {
                acceptProviderResult(requestedTrack, requestedUri, requestedGeneration,
                        result, null, attemptId);
            }

            @Override public void onStage(String sourceName) {
                handler.post(() -> acceptLoadingStage(requestedUri, requestedGeneration,
                        attemptId, sourceName));
            }

            @Override public void onError(String error) {
                handler.post(() -> acceptError(requestedTrack, requestedUri,
                        requestedGeneration, error, attemptId));
            }
        };
    }

    private void acceptLoadingStage(String requestedUri, int requestedGeneration,
                                    long attemptId, String sourceName) {
        if (sourceName == null || sourceName.isEmpty()) return;
        if (attemptId != 0L && attemptId != automaticAttemptId) return;
        if (!policy.accepts(requestedGeneration, requestedUri)) return;
        if (!"loading".equals(status) || document != null) return;
        if (sourceName.equals(loadingStage)) return;
        loadingStage = sourceName;
        notifyState(snapshot());
    }

    /** Re-reads the stored state once a held-back source becomes due, then plans again. */
    private void replan() {
        if (replanning || track == null) return;
        replanning = true;
        final SpotifyTrack requestedTrack = track;
        final String requestedUri = policy.trackUri();
        final int requestedGeneration = policy.generation();
        final boolean includeLocal = !localTried;
        NativeRuntime.LYRICS_IO.execute(() -> {
            LyricsCatalog.View view = null;
            try {
                view = LyricsCatalog.current(context, requestedTrack, includeLocal);
                finalizeSeat(view);
            } catch (Throwable ignored) {
            }
            final LyricsCatalog.View planned = view;
            handler.post(() -> {
                replanning = false;
                if (!policy.accepts(requestedGeneration, requestedUri)) return;
                if (planned == null) {
                    pendingPlan = null;
                    return;
                }
                if (!planned.readable) {
                    // Keep the last plan and retry the read later: a failed snapshot is not a
                    // settled, empty catalog.
                    nextFetchAtMs = snapshotClock.getAsLong() + RETRY_MS;
                    return;
                }
                if (!applyView(planned)) {
                    replan();
                    return;
                }
                if (planned.document != null) {
                    publishSeat(requestedTrack, requestedUri, requestedGeneration,
                            planned.document, planned.sourceRevision);
                }
                schedule(planned, false);
                maybeFetch();
            });
        });
    }

    /**
     * Publishes the catalog seat. The catalog already decided it, so there is no quality gate
     * here: a manual pick, an Auto upgrade, and a restart all render exactly what the seat names.
     * Canonical identity still decides invalidation: an equal digest keeps every derived artifact.
     *
     * @return false when nothing changed on screen (same candidate, stale track, or empty rows)
     */
    private boolean publishSeat(SpotifyTrack requestedTrack, String requestedUri,
                                int requestedGeneration, LyricsDocument result, int sourceRevision) {
        if (result == null || result.lines.isEmpty() || orgAccessBlocked(result)) return false;
        if (!policy.accepts(requestedGeneration, requestedUri)) {
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.STALE_RESULT_REJECTED);
            return false;
        }
        String candidateId = result.catalogCandidateId == null ? "" : result.catalogCandidateId;
        if (document != null && !candidateId.isEmpty() && candidateId.equals(displayedCandidateId)) {
            boolean refreshedOrigin = document.spicyOrgFetchedAtMs != result.spicyOrgFetchedAtMs;
            if (refreshedOrigin) {
                // Active layer callbacks own this document. Refresh response metadata in place.
                document.spicyOrgFetchedAtMs = result.spicyOrgFetchedAtMs;
                document.spicyOrgRawPayload = result.spicyOrgRawPayload;
                document.spicyOrgSource = result.spicyOrgSource;
                document.spicyOrgUploader = result.spicyOrgUploader;
                document.spicyOrgUploaderUrl = result.spicyOrgUploaderUrl;
                document.spicyOrgMaker = result.spicyOrgMaker;
                document.spicyOrgMakerUrl = result.spicyOrgMakerUrl;
                document.songWriters = result.songWriters;
                canonicalSource = LyricsDocument.copyOf(result);
            }
            if (refreshedOrigin) {
                syncDocumentLayerFlags();
                notifyDocument(snapshot(), document);
                return true;
            }
            return false;
        }
        CanonicalBase incoming = CanonicalBase.fromDocument(requestedUri, result);
        CanonicalBaseAdoption.Outcome outcome = CanonicalBaseAdoption.evaluate(
                session != null, session == null ? "" : session.identity.canonicalDigest,
                incoming.digest);
        if (outcome == CanonicalBaseAdoption.Outcome.REPLACE && !joinedUpcomingLayers.isEmpty()) {
            stopUpcoming(false);
        }
        displayedCandidateId = candidateId;
        if (outcome == CanonicalBaseAdoption.Outcome.UNCHANGED && document != null) {
            // Another candidate with identical canonical content: publish its provider metadata
            // but keep the source revision, artifacts, and the input owned by active runs.
            refreshEqualSource(result);
            status = "ready";
            loadingStage = "";
            syncDocumentLayerFlags();
            notifyDocument(snapshot(), document);
            return true;
        }
        // withReplacedBase increments the source revision and drops artifacts tied to the old
        // digest, which is the whole invalidation axis for a source change.
        session = session == null
                ? LyricSession.of(incoming, requestedGeneration, sourceRevision)
                : session.withReplacedBase(incoming);
        document = result;
        canonicalSource = LyricsDocument.copyOf(result);
        status = "ready";
        loadingStage = "";
        LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.FRESH_SOURCE_ACQUIRED);
        if (outcome == CanonicalBaseAdoption.Outcome.REPLACE) {
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.SOURCE_REPLACED);
        }
        Snapshot snapshot = snapshot();
        LyricsDocument published = publishedProjection(result);
        for (RequestRecord request : takeRequests(requestedGeneration)) {
            request.callback.onSuccess(LyricsDocument.copyOf(published));
        }
        notifyDocument(snapshot, result);
        if (foreground == null) startDetection(requestedTrack, result, requestedGeneration);
        return true;
    }

    /** Refreshes a source without retiring detection or lanes that own this same canonical input. */
    private void refreshEqualSource(LyricsDocument result) {
        canonicalSource = LyricsDocument.copyOf(result);
        document.trackId = canonicalSource.trackId;
        document.provider = canonicalSource.provider;
        document.songWriters = canonicalSource.songWriters;
        document.spicyOrgSource = canonicalSource.spicyOrgSource;
        document.spicyOrgUploader = canonicalSource.spicyOrgUploader;
        document.spicyOrgUploaderUrl = canonicalSource.spicyOrgUploaderUrl;
        document.spicyOrgMaker = canonicalSource.spicyOrgMaker;
        document.spicyOrgMakerUrl = canonicalSource.spicyOrgMakerUrl;
        document.spicyOrgRawPayload = canonicalSource.spicyOrgRawPayload;
        document.spicyOrgFetchedAtMs = canonicalSource.spicyOrgFetchedAtMs;
        document.type = canonicalSource.type;
        document.language = canonicalSource.language;
        document.fetchSource = canonicalSource.fetchSource;
        document.selectedSource = canonicalSource.selectedSource;
        document.selectionMode = canonicalSource.selectionMode;
        document.selectionOverride = canonicalSource.selectionOverride;
        document.catalogCandidateId = canonicalSource.catalogCandidateId;
        document.catalogDelivery = canonicalSource.catalogDelivery;
        document.spicyPackedPayload = canonicalSource.spicyPackedPayload;
        document.spicyEnvelopeNoticePresent = canonicalSource.spicyEnvelopeNoticePresent;
        document.spicyQueryStatus = canonicalSource.spicyQueryStatus;
        document.spicyFormat = canonicalSource.spicyFormat;
        document.spicyPoisoned = canonicalSource.spicyPoisoned;
        document.spicyQualityReason = canonicalSource.spicyQualityReason;
        document.durationMs = canonicalSource.durationMs;
        document.startTimeMs = canonicalSource.startTimeMs;
        document.generation = canonicalSource.generation;
        document.processingVersion = canonicalSource.processingVersion;
        document.detectedChinese = canonicalSource.detectedChinese;
        document.detectedScripts.clear();
        document.detectedScripts.addAll(canonicalSource.detectedScripts);
        // Lanes already own worker copies. Future refreshes must read the new provider baseline.
        document.lines.clear();
        for (com.eza.spicyex.lyrics.LyricsLine line : canonicalSource.lines) {
            document.lines.add(com.eza.spicyex.lyrics.LyricsLine.copyOf(line));
        }
        document.appliedLines.clear();
        if (detectionArtifact != null && session != null
                && session.base.digest.equals(detectionArtifact.canonicalDigest)) {
            applyDetection(session.base, detectionArtifact, document);
            applyDetection(session.base, detectionArtifact, canonicalSource);
        }
    }

    /**
     * Provider deliveries are outcomes, not display decisions. Each is committed to the catalog
     * (adapters stamp what they stored; anything else is committed here), then the seat is re-read
     * and published only when it changed. A manual pin therefore never moves, and callback order
     * cannot flip an equal-ranked incumbent.
     */
    private void acceptProviderResult(SpotifyTrack requestedTrack, String requestedUri,
                                      int requestedGeneration, LyricsDocument result,
                                      LyricsHost.CatalogActionCallback callback) {
        acceptProviderResult(requestedTrack, requestedUri, requestedGeneration, result, callback, 0L);
    }

    private void acceptProviderResult(SpotifyTrack requestedTrack, String requestedUri,
                                      int requestedGeneration, LyricsDocument result,
                                      LyricsHost.CatalogActionCallback callback, long attemptId) {
        if (result == null || result.lines.isEmpty()) {
            // An empty success is a failed fetch, not a document.
            handler.post(() -> {
                acceptError(requestedTrack, requestedUri, requestedGeneration, "empty result", attemptId);
                completeCatalogAction(callback, false, "No lyrics returned");
            });
            return;
        }
        final boolean includeLocal = !localTried;
        NativeRuntime.LYRICS_IO.execute(() -> {
            boolean stored = false;
            LyricsCatalog.View view = null;
            try {
                stored = CatalogAdapters.commitDelivered(context, requestedTrack, result);
                view = LyricsCatalog.current(context, requestedTrack, includeLocal);
                finalizeSeat(view);
            } catch (Throwable error) {
                NativeSpicyLyricsHook.dbg("acceptProviderResult",
                        "catalog commit failed: " + error.getClass().getSimpleName());
            }
            final boolean durable = stored;
            final LyricsCatalog.View seated = view;
            // A stored delivery may still be ineligible for Auto. Preserve the adapter's
            // provenance and judge fallback against the same state as the seat.
            final boolean refused = seated == null
                    ? CatalogAdapters.isRefusedFallback(context, requestedTrack, result)
                    : CatalogAdapters.isRefusedFallback(seated.policy, seated.state,
                            seated.trackId, result);
            handler.post(() -> acceptProviderView(requestedTrack, requestedUri,
                    requestedGeneration, result, callback, durable, seated, refused, attemptId));
        });
    }

    /** Applies provider completion only while its catalog snapshot is still current. */
    void acceptProviderView(SpotifyTrack requestedTrack, String requestedUri,
                            int requestedGeneration, LyricsDocument result,
                            LyricsHost.CatalogActionCallback callback, boolean durable,
                            LyricsCatalog.View seated, boolean refused) {
        acceptProviderView(requestedTrack, requestedUri, requestedGeneration, result, callback,
                durable, seated, refused, 0L);
    }

    void acceptProviderView(SpotifyTrack requestedTrack, String requestedUri,
                            int requestedGeneration, LyricsDocument result,
                            LyricsHost.CatalogActionCallback callback, boolean durable,
                            LyricsCatalog.View seated, boolean refused, long attemptId) {
        if (!policy.accepts(requestedGeneration, requestedUri)) {
            LyricPipelineMetrics.increment(
                    LyricPipelineMetrics.Counter.STALE_RESULT_REJECTED);
            completeCatalogAction(callback, false, "Track changed");
            return;
        }
        // The catalog can keep a late upgrade. An offscreen run keeps its original input;
        // playback joins only if that same canonical digest wins when the track actually starts.
        if (foreground != null && preparingUpcoming) return;
        if (attemptId != 0L && attemptId == automaticAttemptId && requestedUri.equals(loadingUri)) loadingUri = "";
        if (seated != null && !seated.readable) {
            // No snapshot to apply: keep the delivery fallback policy and never clear or replace
            // the displayed base from an unreadable state.
            seated = null;
        }
        if (seated != null && !applyView(seated)) {
            replan();
            completeCatalogAction(callback, durable || document != null, "Source checked; newer state retained");
            return;
        }
        if (seated != null && seated.document != null) {
            publishSeat(requestedTrack, requestedUri, requestedGeneration,
                    seated.document, seated.sourceRevision);
        } else if (document == null && !refused) {
            // Nothing renders from the catalog (a failed write, or a source Auto may not
            // use): show the delivery for this visit without claiming it is stored.
            publishSeat(requestedTrack, requestedUri, requestedGeneration, result, 1);
        } else if (document == null) {
            status = "loading";
        }
        schedule(seated, true);
        if (document == null && (pendingPlan == null || !pendingPlan.fetches())) {
            reportNoLyrics(requestedGeneration, "Source not eligible for this track");
        }
        maybeFetch();
        completeCatalogAction(callback, durable || document != null,
                durable ? "Source checked"
                        : refused ? "Source not used" : "Source checked; not saved");
    }

    // --- Catalog source-picker operations ---
    //
    // Every op is one catalog command: selecting stored data makes zero requests, and every render
    // publishes the committed seat so Sound/Meaning invalidation and all surfaces stay consistent.
    // Results post back to the handler thread.

    /** Picker rows for the current track, resolved off-thread and posted back. */
    void pickerRows(LyricsHost.CatalogPickerRowsCallback callback) {
        String uri = policy.trackUri();
        if (callback == null) return;
        if (track == null || uri.isEmpty()) {
            handler.post(() -> callback.onRows(uri, java.util.Collections.emptyList()));
            return;
        }
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                String bare = CatalogSource.bareTrackId(uri);
                // Read-only picker: an unreadable store shows no rows and changes nothing. It must
                // not stand in for an empty catalog or write an outcome.
                CatalogState state = CatalogStore.read(context, bare).state;
                CatalogPolicy sources = CatalogPolicy.read(context);
                CatalogResolver.Resolution auto = state.candidates.isEmpty() ? null
                        : CatalogDecisions.autoResolution(state, sources);
                java.util.List<CatalogPickerModel.Row> rows = CatalogPickerModel.build(
                        state.candidates, state.statuses(), state.selection, auto, sources);
                long trackBytes = bare.isEmpty() ? 0L
                        : CatalogStore.payloadBytesForTrack(context, bare);
                java.util.List<CatalogPickerModel.Row> displayed = new java.util.ArrayList<>();
                for (CatalogPickerModel.Row row : rows) {
                    displayed.add(row.kind == CatalogPickerModel.RowKind.ACTION_DELETE_TRACK
                            ? row.withSubtitle(com.eza.spicyex.lyrics.catalog.CatalogStorage
                                    .formatBytes(trackBytes) + " stored on device")
                            : row);
                }
                handler.post(() -> {
                    try {
                        callback.onRows(uri, java.util.Collections.unmodifiableList(displayed));
                    } catch (Throwable ignored) {
                    }
                });
            } catch (Throwable ignored) {
                handler.post(() -> callback.onRows(uri, java.util.Collections.emptyList()));
            }
        });
    }

    String catalogTrackUri() {
        return policy.trackUri();
    }

    /** The acquisition fetch owns {@code loadingUri} from launch until its outcome is accepted. */
    boolean catalogFetchInFlight() {
        return !loadingUri.isEmpty() && loadingUri.equals(policy.trackUri());
    }

    /** Reads before writing; a failed or stale import leaves every saved candidate and pin intact. */
    void importLocalLyrics(String expectedTrackUri, android.net.Uri file,
                           LyricsHost.CatalogActionCallback callback) {
        SpotifyTrack current = track;
        String uri = policy.trackUri();
        int generation = policy.generation();
        if (!uri.equals(expectedTrackUri)) {
            completeCatalogAction(callback, false, "Track changed");
            return;
        }
        if (current == null || file == null || CatalogSource.bareTrackId(uri).isEmpty()) {
            completeCatalogAction(callback, false, "Unsupported track or file");
            return;
        }
        if (importingLocalLyrics) {
            completeCatalogAction(callback, false, "Import already running");
            return;
        }
        importingLocalLyrics = true;
        LyricsHost.CatalogActionCallback completion = (ok, detail) -> {
            importingLocalLyrics = false;
            completeCatalogAction(callback, ok, detail);
        };
        NativeRuntime.LYRICS_IO.execute(() -> {
            com.eza.spicyex.lyrics.catalog.CatalogCandidate candidate;
            try {
                candidate = com.eza.spicyex.lyrics.providers.LocalLyricsImport.read(current,
                        context.getContentResolver().openInputStream(file), System.currentTimeMillis());
            } catch (Exception error) {
                completeCatalogAction(completion, false, "Could not read a supported TTML file (maximum 4 MiB)");
                return;
            }
            handler.post(() -> {
                if (!policy.accepts(generation, uri)) {
                    completeCatalogAction(completion, false, "Track changed");
                    return;
                }
                runCatalogCommand(LyricsCatalog.importLocal(candidate, current), completion, "Lyrics imported");
            });
        });
    }

    /** Pins one stored candidate as this track's manual selection and renders it. */
    void selectCatalogCandidate(String candidateId, LyricsHost.CatalogActionCallback callback) {
        if (candidateId == null || candidateId.isEmpty()) {
            completeCatalogAction(callback, false, "No current track or candidate");
            return;
        }
        runCatalogCommand(LyricsCatalog.select(candidateId), callback, "Source selected");
    }

    /** Drops the manual pin and re-elects the automatic winner from stored candidates. */
    void resetCatalogToAuto(LyricsHost.CatalogActionCallback callback) {
        runCatalogCommand(LyricsCatalog.resetAuto(), callback, "Source selected");
    }

    /** Rejects a wrong match: that provider item is removed and refused from now on. */
    void rejectCatalogCandidate(String candidateId, LyricsHost.CatalogActionCallback callback) {
        if (candidateId == null || candidateId.isEmpty()) {
            completeCatalogAction(callback, false, "Missing candidate");
            return;
        }
        runCatalogCommand(LyricsCatalog.reject(candidateId), callback, "Rejected match");
    }

    /** Deletes one saved candidate; a deleted pin returns the track to Auto in the same commit. */
    void removeCatalogCandidate(String candidateId, LyricsHost.CatalogActionCallback callback) {
        if (candidateId == null || candidateId.isEmpty()) {
            completeCatalogAction(callback, false, "Missing candidate");
            return;
        }
        runCatalogCommand(LyricsCatalog.remove(candidateId), callback,
                "Removed saved candidate");
    }

    /**
     * Runs one user command as one catalog transaction, then publishes the committed seat. When
     * the command leaves nothing to render, the track re-enters acquisition from the new state.
     */
    private void runCatalogCommand(LyricsCatalog.Command command,
                                   LyricsHost.CatalogActionCallback callback, String success) {
        SpotifyTrack current = track;
        String uri = policy.trackUri();
        int generation = policy.generation();
        if (current == null || uri.isEmpty()) {
            completeCatalogAction(callback, false, "No current track");
            return;
        }
        NativeRuntime.LYRICS_IO.execute(() -> {
            LyricsCatalog.View view = null;
            try {
                view = LyricsCatalog.command(context, current, command);
                finalizeSeat(view);
            } catch (Throwable error) {
                NativeSpicyLyricsHook.dbg("runCatalogCommand",
                        "failed: " + error.getClass().getSimpleName());
            }
            final LyricsCatalog.View committed = view;
            handler.post(() -> {
                if (committed == null || !committed.durable) {
                    completeCatalogAction(callback, false, commandFailure(committed));
                    return;
                }
                if (!policy.accepts(generation, uri)) {
                    completeCatalogAction(callback, true, success);
                    return;
                }
                if (committed.document != null) {
                    if (applyView(committed)) {
                        publishSeat(current, uri, generation, committed.document,
                                committed.sourceRevision);
                        schedule(committed, false);
                        maybeFetch();
                    }
                } else {
                    clearCurrent();
                    adoptTrack(current);
                }
                completeCatalogAction(callback, true, success);
            });
        });
    }

    private static String commandFailure(LyricsCatalog.View view) {
        if (view == null) return "Unsupported track";
        if (!view.readable) return "Could not read saved source selection";
        switch (view.outcome) {
            case "missing-candidate":
                return "Saved source is unavailable";
            case "storage-failed":
                return "Could not save source selection";
            default:
                return view.outcome.isEmpty() ? "Could not save source selection" : view.outcome;
        }
    }

    /**
     * Re-adopts the live track when the picker asks about a track during a brief metadata dropout
     * where {@link #clearCurrent()} cleared the adopted track while a surface still shows it.
     */
    private void ensureTrackAdoptedForPicker() {
        if ((track != null && !policy.trackUri().isEmpty()) || hook == null) return;
        try {
            SpotifyTrack live = hook.getCurrentTrackSafely();
            if (live != null && live.uri != null && !live.uri.isEmpty()) {
                adoptTrack(live);
            }
        } catch (Throwable ignored) {
            // Spotify player internals are version-fragile; fall through to the refusal.
        }
    }

    /** Explicit per-source check. The selected row never falls through to another provider. */
    void refreshCatalogSource(CatalogSource.SourceId source,
                              LyricsHost.CatalogActionCallback callback) {
        if (source != null && source != CatalogSource.SourceId.LOCAL) {
            ensureTrackAdoptedForPicker();
        }
        // Read generation after any re-adoption so acceptProviderResult does not drop the result as stale.
        final SpotifyTrack current = track;
        final String uri = policy.trackUri();
        final int generation = policy.generation();
        if (current == null || uri.isEmpty() || source == null || source == CatalogSource.SourceId.LOCAL) {
            completeCatalogAction(callback, false, "No current track or source");
            return;
        }
        try {
            fetchCoordinator.fetchCatalogSource(context, current, generation, source, true,
                    new NativeSpicyLyricsHook.LyricsResultCallback() {
                        @Override public void onSuccess(LyricsDocument result) {
                            acceptProviderResult(current, uri, generation, result, callback);
                        }

                        @Override public void onError(String error) {
                            // F9: the strict source already recorded its terminal outcome.
                            // Recording here counted provider-owned failures twice and told
                            // nothing new about the retry policy.
                            completeCatalogAction(callback, false, error);
                        }
                    });
        } catch (Throwable t) {
            completeCatalogAction(callback, false, t.getMessage());
        }
    }

    /** Explicitly checks every enabled source, in preference order. */
    void refreshAllCatalogSourcesInOrder(LyricsHost.CatalogActionCallback callback) {
        ensureTrackAdoptedForPicker();
        SpotifyTrack current = track;
        String uri = policy.trackUri();
        int generation = policy.generation();
        if (current == null || uri.isEmpty()) {
            completeCatalogAction(callback, false, "No current track");
            return;
        }
        java.util.List<CatalogSource.SourceId> sources =
                CatalogPolicy.read(context).enabledOrder;
        if (sources.isEmpty()) {
            completeCatalogAction(callback, false, "All lyric sources disabled");
            return;
        }
        checkCatalogSourcesInOrder(sources, 0, uri, generation, 0, callback);
    }

    private void checkCatalogSourcesInOrder(java.util.List<CatalogSource.SourceId> sources,
            int index, String uri, int generation, int found,
            LyricsHost.CatalogActionCallback callback) {
        if (!policy.accepts(generation, uri)) {
            completeCatalogAction(callback, false, "Track changed");
            return;
        }
        if (index == sources.size()) {
            completeCatalogAction(callback, true,
                    "Checked " + sources.size() + " sources; " + found + " available");
            return;
        }
        CatalogSource.SourceId source = sources.get(index);
        if (callback != null) callback.onProgress("Checking "
                + CatalogPickerModel.displaySource(source) + " (" + (index + 1)
                + "/" + sources.size() + ")");
        refreshCatalogSource(source, (success, detail) -> {
            if (callback != null) callback.onProgress(
                    CatalogPickerModel.displaySource(source) + ": "
                            + (success ? "Available" : (detail == null ? "Failed" : detail)));
            checkCatalogSourcesInOrder(sources, index + 1, uri, generation,
                    found + (success ? 1 : 0), callback);
        });
    }

    /** Runs both explicit-check adapters; each commits and the seat decides what renders. */
    void checkOtherCatalogSources(LyricsHost.CatalogActionCallback callback) {
        if (track == null || policy.trackUri().isEmpty()) {
            completeCatalogAction(callback, false, "No current track");
            return;
        }
        java.util.concurrent.atomic.AtomicInteger remaining =
                new java.util.concurrent.atomic.AtomicInteger(2);
        java.util.concurrent.atomic.AtomicBoolean anySuccess =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        LyricsHost.CatalogActionCallback one = (success, detail) -> {
            if (success) anySuccess.set(true);
            if (remaining.decrementAndGet() == 0) {
                completeCatalogAction(callback, anySuccess.get(),
                        anySuccess.get() ? "Other sources checked" : detail);
            }
        };
        refreshCatalogSource(CatalogSource.SourceId.QQ, one);
        refreshCatalogSource(CatalogSource.SourceId.NETEASE, one);
    }

    /**
     * Deletes every saved row for the current track, including the public release's record and
     * per-track override it would otherwise re-import, then re-enters the miss flow.
     */
    void deleteCatalogTrack(LyricsHost.CatalogActionCallback callback) {
        SpotifyTrack current = track;
        String uri = policy.trackUri();
        int generation = policy.generation();
        if (current == null || uri.isEmpty()) {
            completeCatalogAction(callback, false, "No current track");
            return;
        }
        NativeRuntime.LYRICS_IO.execute(() -> {
            boolean deleted = false;
            try {
                String bare = CatalogSource.bareTrackId(uri);
                if (!bare.isEmpty()) {
                    deleted = CatalogStore.deleteTrack(context, bare) >= 0L;
                    CanonicalSourceCache.remove(context, uri);
                    LyricsSourcePreferences.setTrackOverride(context, bare,
                            (LyricsSourcePreferences.Source) null);
                }
            } catch (Throwable ignored) {
            }
            final boolean ok = deleted;
            handler.post(() -> {
                if (ok && policy.accepts(generation, uri)) {
                    clearCurrent();
                    adoptTrack(current);
                }
                completeCatalogAction(callback, ok,
                        ok ? "Deleted saved lyrics" : "Could not delete saved lyrics");
            });
        });
    }

    /**
     * Settings Save: when the source policy changed, re-seat the current track from stored
     * candidates immediately and plan acquisition under the new policy. No request is made for
     * a seat that already satisfies it.
     */
    void reconcileSources() {
        if (track == null || policy.trackUri().isEmpty() || !canonicalLoadingUri.isEmpty()) return;
        if (CatalogPolicy.read(context).equals(loadedPolicy)) return;
        final SpotifyTrack requestedTrack = track;
        final String requestedUri = policy.trackUri();
        final int requestedGeneration = policy.generation();
        final boolean includeLocal = true;
        NativeRuntime.LYRICS_IO.execute(() -> {
            LyricsCatalog.View view = null;
            try {
                view = LyricsCatalog.load(context, requestedTrack, includeLocal);
                finalizeSeat(view);
            } catch (Throwable ignored) {
            }
            final LyricsCatalog.View reconciled = view;
            handler.post(() -> {
                if (reconciled == null || !policy.accepts(requestedGeneration, requestedUri)
                        || !applyView(reconciled)) {
                    return;
                }
                autoAttempts = 0;
                localTried = false;
                attemptedSources.clear();
                schedule(reconciled, false);
                LyricsSessionSeatTransition.Action action = LyricsSessionSeatTransition.reconcile(
                        document != null, reconciled.document != null, pendingPlan != null);
                if (action == LyricsSessionSeatTransition.Action.PUBLISH_SEAT) {
                    publishSeat(requestedTrack, requestedUri, requestedGeneration,
                            reconciled.document, reconciled.sourceRevision);
                } else if (action == LyricsSessionSeatTransition.Action.RETIRE_LOADING
                        || action == LyricsSessionSeatTransition.Action.RETIRE_NO_LYRICS) {
                    retireDisplayedBase(action == LyricsSessionSeatTransition.Action.RETIRE_LOADING,
                            requestedGeneration, settledReason(reconciled.plan));
                }
                maybeFetch();
            });
        });
    }

    /** Withdraws an ineligible Auto base while keeping the current track and generation alive. */
    private void retireDisplayedBase(boolean acquisitionPlanned, int requestedGeneration,
                                     String settledReason) {
        if (!joinedUpcomingLayers.isEmpty()) stopUpcoming(false);
        document = null;
        canonicalSource = null;
        session = null;
        displayedCandidateId = "";
        detectionArtifact = null;
        awaitingDetection = false;
        startedBeforeDetection.clear();
        secondaryProcessing.cancelActive();
        detectionSession.cancelActive();
        status = acquisitionPlanned ? "loading" : "no_lyrics";
        noLyricsReason = acquisitionPlanned ? ""
                : settledReason == null ? "Lyrics unavailable" : settledReason;
        Snapshot retired = snapshot();
        notifyDocument(retired, null);
        if (!acquisitionPlanned) {
            for (RequestRecord request : takeRequests(requestedGeneration)) {
                request.callback.onError(noLyricsReason);
            }
        }
        notifyState(retired);
    }

    private void completeCatalogAction(LyricsHost.CatalogActionCallback callback,
                                       boolean success, String detail) {
        if (callback == null) return;
        handler.post(() -> {
            try {
                callback.onComplete(success, detail == null ? "" : detail);
            } catch (Throwable error) {
                Diagnostics.warn("LyricsSessionManager", "catalogActionCallback", error);
            }
        });
    }

    /**
     * An automatic fetch ended without a delivery. Adapters already committed each source's
     * outcome, so the next attempt (if any) is planned from stored state. A failed optional
     * refresh never replaces a rendered base with an error state.
     */
    private void acceptError(SpotifyTrack requestedTrack, String requestedUri,
                             int requestedGeneration, String error, long attemptId) {
        if (!policy.accepts(requestedGeneration, requestedUri)) return;
        if (attemptId != 0L && attemptId != automaticAttemptId) return;
        if (attemptId != 0L && requestedUri.equals(loadingUri)) loadingUri = "";
        planAfterAttempt(requestedTrack, requestedUri, requestedGeneration, error);
    }

    private void planAfterAttempt(SpotifyTrack requestedTrack, String requestedUri,
                                  int requestedGeneration, String error) {
        final boolean includeLocal = !localTried;
        NativeRuntime.LYRICS_IO.execute(() -> {
            LyricsCatalog.View view = null;
            try {
                view = LyricsCatalog.current(context, requestedTrack, includeLocal);
            } catch (Throwable ignored) {
            }
            final LyricsCatalog.View planned = view;
            handler.post(() -> {
                if (!policy.accepts(requestedGeneration, requestedUri)) return;
                // Another attempt may already be armed or running; never double-book one.
                if (pendingPlan != null || requestedUri.equals(loadingUri)) return;
                schedule(planned, true);
                if (document == null && (pendingPlan == null || !pendingPlan.fetches())) {
                    reportNoLyrics(requestedGeneration, error);
                }
                maybeFetch();
            });
        });
    }

    /**
     * Re-runs one derived layer for the current track after its settings changed.
     *
     * <p>Render surfaces call this instead of owning a provider run: the session is the only
     * scheduler, so a settings change costs one run no matter how many surfaces are open.
     */
    void refreshLayer(com.eza.spicyex.lyrics.session.LayerKind layer) {
        if (track == null || document == null || policy.trackUri().isEmpty()) return;
        markStartedBeforeDetection(layer);
        retireUpcomingLayer(layer);
        if (layer == com.eza.spicyex.lyrics.session.LayerKind.MEANING) {
            LyricsDocumentProcessor.resetMeaningLayer(context, document);
        } else {
            LyricsDocumentProcessor.resetSoundLayer(context, document);
        }
        // Drop what the layer was showing as well. Publication composes from the session, so a
        // retained artifact would keep the old output on screen through the refresh.
        if (session != null) session = session.withLayer(layer, LayerState.absent(layer));
        // Do not publish the cleared intermediate state: surfaces would flash empty readings or
        // translations before the lane refills them. Publication happens on layer completion, and
        // a layer with no work still completes, so turning a layer off still reaches every surface.
        startSharedProcessing(track, document, policy.generation(),
                java.util.Collections.emptySet(), java.util.EnumSet.of(layer));
    }

    /** A user-initiated layer must not wait on detection, and must not cost the other layer its run. */
    private void markStartedBeforeDetection(LayerKind layer) {
        if (awaitingDetection) startedBeforeDetection.add(layer);
    }

    private void scheduleSoundSettingsCheck() {
        handler.removeCallbacks(soundSettingsCheck);
        handler.postDelayed(soundSettingsCheck, SOUND_SETTINGS_SETTLE_MS);
    }

    /**
     * Rebuilds readings when their settings changed and no surface already asked for it.
     *
     * <p>An open lyrics screen refreshes the session itself, but only when its own visible text
     * changed. Hidden readings, or a change made while the lane was running (which retires that
     * run), would otherwise leave HyperGlow and Android Auto on the old mode until the next track.
     */
    void refreshSoundForSettings() {
        // A run still waiting on detection reads the settings when it starts.
        if (document == null || session == null
                || awaitingDetection && !startedBeforeDetection.contains(LayerKind.SOUND)) return;
        if (soundInputs.equals(currentSoundInputs(document))) return;
        refreshLayer(LayerKind.SOUND);
    }

    private String currentSoundInputs(LyricsDocument input) {
        return renderConfig().transliterationEnabled + "|"
                + LyricsDocumentProcessor.currentSoundConfigId(context, input);
    }

    /**
     * Explicit model action. Keeps the displayed artifact while the paid/reuse run settles.
     *
     * @return one stable reason for acceptance or refusal
     */
    AiRequestStartResult requestAiLayer(LayerKind layer) {
        if (layer == null || track == null || document == null || policy.trackUri().isEmpty()) {
            return AiRequestStartResult.INVALID_CONTEXT;
        }
        if (!new AiSettings(context).isConfigured()) {
            return AiRequestStartResult.NOT_CONFIGURED;
        }
        if (session != null) {
            LayerState layerState = session.layer(layer);
            if (layerState.status == LayerStatus.PROCESSING
                    && layerState.authority == LayerAuthority.AI) {
                return AiRequestStartResult.ALREADY_IN_FLIGHT;
            }
        }
        markStartedBeforeDetection(layer);
        retireUpcomingLayer(layer);
        if (layer == LayerKind.MEANING) {
            LyricsDocumentProcessor.resetMeaningLayer(context, document);
        } else {
            LyricsDocumentProcessor.resetSoundLayer(context, document);
        }
        return startSharedProcessing(track, document, policy.generation(),
                java.util.EnumSet.of(layer), java.util.EnumSet.of(layer)).contains(layer)
                ? AiRequestStartResult.STARTED : AiRequestStartResult.NOTHING_TO_DO;
    }

    void paidStatus(LyricsHost.CatalogActionCallback callback) {
        final String trackId = session == null ? "" : session.base.trackId;
        final int meaningEpoch = session == null
                ? -1 : AiHarnessEpoch.ofArtifact(session.meaning.artifact);
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                String report = AIPaidArtifactCache.linkageStatus(context, trackId, meaningEpoch);
                handler.post(() -> callback.onComplete(true, report));
            } catch (Throwable unavailable) {
                handler.post(() -> callback.onComplete(false, "storage_unavailable"));
            }
        });
    }

    void paidEntries(LyricsHost.CatalogActionCallback callback) {
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                String entries = AIPaidArtifactCache.entryList(context);
                handler.post(() -> callback.onComplete(true, entries));
            } catch (Throwable unavailable) {
                handler.post(() -> callback.onComplete(false, "storage_unavailable"));
            }
        });
    }

    void forgetPaidEntry(String entryKey, LyricsHost.CatalogActionCallback callback) {
        if (!AIPaidArtifactCache.isEntryKey(entryKey)) {
            callback.onComplete(false, "invalid_entry_key");
            return;
        }
        NativeRuntime.LYRICS_IO.execute(() -> {
            boolean removed = AIPaidArtifactCache.removeEntry(context, entryKey);
            handler.post(() -> callback.onComplete(removed,
                    removed ? "removed entry=" + entryKey : "missing_or_storage_unavailable"));
        });
    }

    /** Offscreen verification through the same paid run boundary, without any acquisition. */
    void replaySavedMeaning(String candidateId, LyricsHost.CatalogActionCallback callback) {
        final String target = renderConfig().translationTarget;
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                com.eza.spicyex.lyrics.catalog.CatalogCandidate candidate =
                        com.eza.spicyex.lyrics.catalog.CatalogStore.candidateById(context, candidateId);
                com.eza.spicyex.lyrics.session.CanonicalSourceCodec.Record source =
                        com.eza.spicyex.lyrics.catalog.LyricsCatalog.decode(candidate);
                if (source == null) {
                    handler.post(() -> callback.onComplete(false, "source_unavailable"));
                    return;
                }
                AiSettings settings = new AiSettings(context);
                CanonicalBase base = CanonicalBase.fromDocument("spotify:track:" + candidate.trackId, source.document);
                com.eza.spicyex.lyrics.ai.AiMeaningRun.Result saved = com.eza.spicyex.lyrics.ai.AiMeaningRun.run(
                        context, settings, base, source.document, null,
                        settings.meaningFlow() == AiSettings.MeaningFlow.GOOGLE_DRAFT,
                        target, false, new com.eza.spicyex.lyrics.ai.AiSignal(), null);
                handler.post(() -> callback.onComplete(saved.hasArtifact(), saved.hasArtifact()
                        ? "reused candidate=" + candidateId + " route=" + candidate.sourceId.id
                                + " upstream=" + candidate.upstreamSource() + " rows=" + saved.artifact.size()
                        : "missing_or_incompatible"));
            } catch (Throwable unavailable) {
                handler.post(() -> callback.onComplete(false, "storage_unavailable"));
            }
        });
    }

    /** Reads paid output only. It never enters the lane scheduler or acquires a Google draft. */
    void replayPaidLayer(LayerKind layer, LyricsHost.CatalogActionCallback callback) {
        if (layer == null || session == null || document == null || track == null) {
            callback.onComplete(false, "invalid_context");
            return;
        }
        final LayerState previous = session.layer(layer);
        if (previous.status == LayerStatus.PROCESSING) {
            callback.onComplete(false, "already_in_flight");
            return;
        }
        final CanonicalBase base = session.base;
        final LyricsDocument currentDocument = document;
        final LyricsDocument input = LyricsDocument.copyOf(canonicalSource == null ? document : canonicalSource);
        final int generation = policy.generation();
        final String uri = policy.trackUri();
        final LyricsRenderConfig config = renderConfig();
        final String aiSettingsId = new AiSettings(context).replayFingerprint();
        final String settingsId = layer == LayerKind.MEANING
                ? LyricsDocumentProcessor.meaningConfigId(context)
                : LyricsDocumentProcessor.currentSoundConfigId(context, input);
        final MeaningArtifact google = session.meaning.artifact instanceof MeaningArtifact
                ? ((MeaningArtifact) session.meaning.artifact).googleBaseline() : null;
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                AiSettings settings = new AiSettings(context);
                DerivedLayerArtifact artifact;
                if (layer == LayerKind.MEANING) {
                    artifact = com.eza.spicyex.lyrics.ai.AiMeaningRun.run(context, settings, base, input,
                            google, settings.meaningFlow() == AiSettings.MeaningFlow.GOOGLE_DRAFT,
                            config.translationTarget, false, new com.eza.spicyex.lyrics.ai.AiSignal(), null).artifact;
                } else {
                    // Recover the local cache, never use the displayed AI overlay as gap coverage.
                    LyricsDocumentProcessor.resetSoundLayer(context, input);
                    com.eza.spicyex.lyrics.cache.ProcessedLyricsCache.applySound(context, input, base,
                            LyricsDocumentProcessor.currentSoundConfigId(context, input));
                    java.util.List<com.eza.spicyex.lyrics.session.SoundEntry> local = new ArrayList<>();
                    for (com.eza.spicyex.lyrics.session.CanonicalRow row : base.rows) {
                        if (row.index >= 0 && row.index < input.lines.size()) {
                            local.add(com.eza.spicyex.lyrics.session.SoundEntry.fromLine(row, input.lines.get(row.index)));
                        }
                    }
                    if (previous.artifact instanceof com.eza.spicyex.lyrics.session.SoundArtifact) {
                        com.eza.spicyex.lyrics.session.SoundArtifact displayed =
                                (com.eza.spicyex.lyrics.session.SoundArtifact) previous.artifact;
                        for (String id : displayed.rowIds()) {
                            if (com.eza.spicyex.lyrics.ai.AiSoundOverlay.hasDeterministicCoverage(displayed.sound(id))) {
                                local.add(displayed.sound(id));
                            }
                        }
                    }
                    com.eza.spicyex.lyrics.session.SoundArtifact baseline =
                            new com.eza.spicyex.lyrics.session.SoundArtifact(base.digest, settingsId,
                                    new com.eza.spicyex.lyrics.session.LayerProvenance(LayerAuthority.DETERMINISTIC,
                                            "local-romanizer", settingsId, System.currentTimeMillis()), local, false);
                    com.eza.spicyex.lyrics.ai.AiSoundRun.Result saved = com.eza.spicyex.lyrics.ai.AiSoundRun.run(
                            context, settings, base, input, baseline,
                            com.eza.spicyex.lyrics.ai.AiContract.ORTHOGRAPHY_LATIN, settings.soundUsesBaseline(),
                            false, new com.eza.spicyex.lyrics.ai.AiSignal(), null, romanizationOptions(config, input));
                    if (saved.artifact == null) artifact = null;
                    else {
                        for (String id : saved.artifact.rowIds()) local.add(saved.artifact.sound(id));
                        artifact = new com.eza.spicyex.lyrics.session.SoundArtifact(base.digest,
                                saved.artifact.configId, saved.artifact.provenance, local, false);
                    }
                }
                handler.post(() -> {
                    String currentSettings = layer == LayerKind.MEANING
                            ? LyricsDocumentProcessor.meaningConfigId(context)
                            : LyricsDocumentProcessor.currentSoundConfigId(context, currentDocument);
                    if (session == null || document != currentDocument || generation != policy.generation()
                            || !uri.equals(policy.trackUri()) || !base.digest.equals(session.base.digest)
                            || session.layer(layer) != previous || !settingsId.equals(currentSettings)
                            || !aiSettingsId.equals(new AiSettings(context).replayFingerprint())) {
                        callback.onComplete(false, "stale_context");
                    } else if (artifact == null) {
                        callback.onComplete(false, "missing_or_incompatible");
                    } else {
                        adoptLayerArtifact(layer, artifact, com.eza.spicyex.lyrics.session.LayerFailure.NONE,
                                currentDocument, generation);
                        notifyDocument(snapshot(), document);
                        int epoch = AiHarnessEpoch.ofArtifact(artifact);
                        callback.onComplete(true, "reused layer=" + layer + " rows=" + artifact.size()
                                + " epoch=" + epoch + " legacy="
                                + AiHarnessEpoch.isLegacy(epoch, layer));
                    }
                });
            } catch (Throwable unavailable) {
                handler.post(() -> callback.onComplete(false, "storage_unavailable"));
            }
        });
    }

    /** Drops the accepted AI overlay and republishes the canonical baseline only. */
    void restoreLayer(LayerKind layer) {
        if (layer == null || document == null || session == null) return;
        // Layer-scoped: the sibling lane keeps its run, so it still completes (or stays
        // explicitly retryable) instead of stranding in PROCESSING with its work cancelled.
        retireUpcomingLayer(layer);
        secondaryProcessing.cancelLayer(layer);
        session = session.withLayer(layer, withoutAiOutput(session.layer(layer)));
        // Keep the processing input identity: the sibling lane still addresses this document.
        // notifyDocument composes the restored layer from session state for every subscriber.
        syncDocumentLayerFlags();
        notifyDocument(snapshot(), document);
    }

    /** What a layer shows once its AI output is gone: Google's translation, the engines' readings. */
    private static LayerState withoutAiOutput(LayerState state) {
        DerivedLayerArtifact kept = state.artifact;
        if (kept != null && kept.provenance != null
                && kept.provenance.authority == LayerAuthority.AI) {
            kept = kept instanceof MeaningArtifact ? ((MeaningArtifact) kept).googleBaseline()
                    : kept instanceof com.eza.spicyex.lyrics.session.SoundArtifact
                    ? com.eza.spicyex.lyrics.ai.AiSoundOverlay.withoutOverlay(
                            (com.eza.spicyex.lyrics.session.SoundArtifact) kept) : null;
        }
        return kept == null || kept.isEmpty() ? LayerState.absent(state.kind)
                : LayerState.absent(state.kind).withArtifact(LayerStatus.READY, kept, "");
    }

    /**
     * Clears a user-selected cache as one live-session transaction.
     *
     * <p>Retiring the lanes before deleting storage prevents an already-running completion from
     * immediately writing the stale artifact back. Derived clears then reset and re-run that layer
     * so every mounted surface receives the newly computed result. A lyrics-response clear drops
     * only the current track's cached response and canonical source, then reloads that track
     * from providers; the rest of the cached library is left intact.
     */
    void clearCache(CacheClearKind kind) {
        if (kind == null) return;
        if (kind == CacheClearKind.TRANSLATION || kind == CacheClearKind.TRANSLITERATION) {
            retireUpcomingLayer(kind == CacheClearKind.TRANSLATION ? LayerKind.MEANING : LayerKind.SOUND);
        } else {
            stopUpcoming(false);
        }
        switch (kind) {
            case TRANSLATION:
                secondaryProcessing.cancelLayer(LayerKind.MEANING);
                LyricCaches.clearGoogle(context);
                LyricCaches.clearMeaningArtifacts(context);
                AIPaidArtifactCache.clearLayer(context, LayerKind.MEANING);
                refreshLayer(LayerKind.MEANING);
                break;
            case TRANSLITERATION:
                secondaryProcessing.cancelLayer(LayerKind.SOUND);
                LyricCaches.clearSoundArtifacts(context);
                AIPaidArtifactCache.clearLayer(context, LayerKind.SOUND);
                refreshLayer(LayerKind.SOUND);
                break;
            case AI:
                EnumSet<LayerKind> interrupted = EnumSet.noneOf(LayerKind.class);
                if (session != null) for (LayerKind layer : LayerKind.values()) {
                    LayerState state = session.layer(layer);
                    // An AI run is what this clear ends; restarting it would buy the answer again.
                    if (state.status == LayerStatus.PROCESSING && state.authority != LayerAuthority.AI) {
                        interrupted.add(layer);
                    }
                }
                secondaryProcessing.cancelActive();
                AIPaidArtifactCache.clear(context);
                if (session == null || document == null) break;
                for (LayerKind layer : LayerKind.values()) {
                    session = session.withLayer(layer, withoutAiOutput(session.layer(layer)));
                }
                // The document keeps its identity: detection and restarted lanes address it.
                syncDocumentLayerFlags();
                notifyDocument(snapshot(), document);
                for (LayerKind layer : interrupted) refreshLayer(layer);
                break;
            case LYRICS_RESPONSE:
                secondaryProcessing.cancelActive();
                // Transport cache only: saved song data in the catalog is never a cache.
                String currentUri = policy.trackUri();
                if (!currentUri.isEmpty()) {
                    LyricsResponseCache.remove(context,
                            com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri(currentUri));
                }
                reloadCurrentSource();
                break;
        }
    }

    /**
     * Owner-requested reload: every automatic source is asked again regardless of stored
     * outcomes. The rendered seat stays until a commit elects a different one.
     */
    private void reloadCurrentSource() {
        if (track == null || policy.trackUri().isEmpty()) return;
        fetchCoordinator.invalidate(track);
        loadingUri = "";
        // An explicit reload bypasses the error backoff: the owner just asked for this track now.
        nextFetchAtMs = 0L;
        autoAttempts = 0;
        localTried = false;
        attemptedSources.clear();
        pendingPlan = AcquisitionPlanner.refreshAllInOrder(CatalogPolicy.read(context));
        if (document == null) {
            status = "loading";
            notifyState(snapshot());
        }
        maybeFetch();
    }

    /** Read at use time, not construction: settings can change while a session is alive. */
    private LyricsRenderConfig renderConfig() {
        return LyricsRenderConfig.read(context, SpotifyPlusConfig.from(context));
    }

    private static RomanizationOptions romanizationOptions(LyricsRenderConfig config, LyricsDocument doc) {
        return new RomanizationOptions(config.defaultChineseMode, config.koreanMode,
                config.chineseTones, config.defaultCyrillicMode, config.cyrillicKeepSigns).forDocument(doc);
    }

    /**
     * Runs shared detection, then starts both derived lanes.
     *
     * <p>The canonical base is published immediately; detection fills per-row results from the
     * durable artifact (or the detector for missing rows), persists the merged record, and only
     * then do Sound and Meaning start. A cached artifact makes this one prefs read, so a cached
     * track never enters the detector and never repeats Japanese analysis.
     */
    private void startDetection(SpotifyTrack requestedTrack, LyricsDocument snapshot,
                                int requestedGeneration) {
        if (session == null || session.base.isEmpty()) {
            startSharedProcessing(requestedTrack, snapshot, requestedGeneration);
            return;
        }
        final CanonicalBase base = session.base;
        final LyricsDocument requestedDocument = snapshot;
        final String requestedUri = requestedTrack == null ? "" : requestedTrack.uri;
        awaitingDetection = true;
        startedBeforeDetection.clear();
        detectionSession.start(base, providerTextsOf(snapshot), requestedGeneration,
                (candidateBase, candidateGeneration) -> candidateGeneration == policy.generation()
                        && requestedUri.equals(policy.trackUri())
                        && session != null && session.base.digest.equals(candidateBase.digest),
                (finishedBase, artifact) -> {
                    detectionArtifact = artifact;
                    applyDetection(finishedBase, artifact, requestedDocument);
                    applyDetection(finishedBase, artifact, canonicalSource);
                    // Provider translations resolve only against detection of their own text, so
                    // they are applied once that auxiliary detection exists, not before.
                    LyricsDocumentProcessor.reapplyProviderTranslations(context, requestedDocument);
                    LyricsDocumentProcessor.reapplyProviderTranslations(context, canonicalSource);
                    if (awaitingDetection && requestedDocument == document
                            && requestedGeneration == policy.generation()
                            && requestedUri.equals(policy.trackUri())) {
                        awaitingDetection = false;
                        LyricsDocumentProcessor.recomputePendingFlags(context, requestedDocument);
                        startWaitingLayers(requestedTrack, requestedDocument, requestedGeneration);
                    }
                });
    }

    /** Starts what detection was holding back; a layer the user already started keeps its run. */
    private void startWaitingLayers(SpotifyTrack requestedTrack, LyricsDocument snapshot,
                                    int requestedGeneration) {
        if (startedBeforeDetection.isEmpty()) {
            startSharedProcessing(requestedTrack, snapshot, requestedGeneration);
            return;
        }
        EnumSet<LayerKind> waiting = EnumSet.complementOf(startedBeforeDetection);
        if (waiting.isEmpty()) {
            syncDocumentLayerFlags();
            return;
        }
        if (!waiting.contains(LayerKind.SOUND)) {
            snapshot.romanizationPending = session.sound.status == LayerStatus.PROCESSING;
        }
        if (!waiting.contains(LayerKind.MEANING)) {
            snapshot.translationPending = session.meaning.status == LayerStatus.PROCESSING;
        }
        startSharedProcessing(requestedTrack, snapshot, requestedGeneration,
                java.util.Collections.emptySet(), waiting);
    }

    /** Provider-translation strings on a document, for auxiliary detection. */
    private static java.util.List<String> providerTextsOf(LyricsDocument doc) {
        java.util.List<String> out = new ArrayList<>();
        if (doc == null || doc.lines == null) return out;
        for (com.eza.spicyex.lyrics.LyricsLine line : doc.lines) {
            if (line == null) continue;
            if (!com.eza.spicyex.lyrics.LyricUtils.isBlank(line.providerTranslatedText)) {
                out.add(line.providerTranslatedText);
            }
            if (line.backgroundLines == null) continue;
            for (com.eza.spicyex.lyrics.BackgroundLine background : line.backgroundLines) {
                if (background != null
                        && !com.eza.spicyex.lyrics.LyricUtils.isBlank(background.providerTranslatedText)) {
                    out.add(background.providerTranslatedText);
                }
            }
        }
        return out;
    }

    /** Attaches artifact rows to document lines by canonical row ID; a missing row stays undetected. */
    private static void applyDetection(CanonicalBase base, DetectionArtifact artifact,
                                       LyricsDocument target) {
        if (base == null || artifact == null || target == null) return;
        for (com.eza.spicyex.lyrics.session.CanonicalRow row : base.rows) {
            if (row == null || row.index < 0 || row.index >= target.lines.size()) continue;
            com.eza.spicyex.lyrics.LyricsLine line = target.lines.get(row.index);
            if (line != null) line.detection = artifact.result(row.rowId);
        }
    }

    private void startSharedProcessing(SpotifyTrack requestedTrack, LyricsDocument snapshot,
                                       int requestedGeneration) {
        if (foreground != null) {
            if (!foreground.stillQueuedFor(this)) return;
            preparedInputs = preparationInputs(snapshot);
        } else {
            yieldUpcomingToCurrent();
        }
        EnumSet<LayerKind> needed = EnumSet.allOf(LayerKind.class);
        needed.removeAll(joinUpcoming());
        if (!needed.isEmpty()) {
            startSharedProcessing(requestedTrack, snapshot, requestedGeneration,
                    java.util.Collections.emptySet(), needed);
        }
    }

    private java.util.Set<LayerKind> startSharedProcessing(
            SpotifyTrack requestedTrack, LyricsDocument snapshot, int requestedGeneration,
            java.util.Set<LayerKind> explicitAiRequests,
            java.util.Set<LayerKind> requestedLayers) {
        LyricsRenderConfig config = renderConfig();
        if (requestedLayers.contains(LayerKind.SOUND)) soundInputs = currentSoundInputs(snapshot);
        com.eza.spicyex.lyrics.session.SoundArtifact displayedSound = session != null
                && session.sound.artifact instanceof com.eza.spicyex.lyrics.session.SoundArtifact
                ? (com.eza.spicyex.lyrics.session.SoundArtifact) session.sound.artifact : null;
        java.util.Set<LayerKind> started = secondaryProcessing.start(snapshot.trackId, requestedGeneration, snapshot,
                config.transliterationEnabled, romanizationOptions(config, snapshot),
                displayedSound,
                explicitAiRequests,
                (id, callbackGeneration, callbackSnapshot) -> callbackGeneration == policy.generation()
                        && callbackSnapshot == document
                        && requestedTrack.uri.equals(policy.trackUri()),
                new LyricsSecondaryProcessingSession.Callback() {
                    @Override public void status(String message) {}
                    @Override public void rerender(LayerKind layer, DerivedLayerArtifact partial,
                                                   LyricsDocument processed, String message) {
                        foldLayerDelta(layer, partial, processed, requestedGeneration);
                        publishProcessed(processed, requestedGeneration);
                    }
                    @Override public void progress(LyricsDocument processed, String message) {}
                    @Override public void complete(LayerKind layer, DerivedLayerArtifact artifact,
                                                   com.eza.spicyex.lyrics.session.LayerFailure failure,
                                                   LyricsDocument processed, String message, int changed) {
                        adoptLayerArtifact(layer, artifact, failure, processed, requestedGeneration);
                        publishProcessed(processed, requestedGeneration);
                    }
                }, requestedLayers);
        markLanesRunning(started, snapshot, config, explicitAiRequests);
        // The initial document was published before the asynchronous lanes were started. Publish
        // the processing transition too, otherwise surfaces never see the pending state and their
        // chip indicators remain idle for the entire AI/network request.
        if (!started.isEmpty()) publishProcessed(snapshot, requestedGeneration);
        return started;
    }

    /**
     * Marks the layers whose lanes actually began work as running.
     *
     * <p>A completion callback cannot express this: a layer with nothing to do also completes. The
     * distinction is what the surfaces' progress indicators read, and having it on the session is
     * what lets publication stop reading flags off the mutable document.
     */
    private void markLanesRunning(java.util.Set<LayerKind> started, LyricsDocument snapshot,
                                  LyricsRenderConfig config,
                                  java.util.Set<LayerKind> explicitAiRequests) {
        if (session == null || started.isEmpty()) return;
        com.eza.spicyex.lyrics.ai.AiSettings aiSettings =
                new com.eza.spicyex.lyrics.ai.AiSettings(context);
        for (LayerKind layer : started) {
            LayerState state = session.layer(layer);
            boolean explicitAi = explicitAiRequests != null && explicitAiRequests.contains(layer);
            boolean automaticAi = aiSettings.canRequest() && (layer == LayerKind.SOUND
                    ? aiSettings.pronunciationAutomatic() : aiSettings.translationAutomatic());
            session = session.withLayer(layer, state.processing(
                    explicitAi || automaticAi ? LayerAuthority.AI
                            : layer == LayerKind.SOUND
                            ? LayerAuthority.DETERMINISTIC : LayerAuthority.MACHINE,
                    layer == LayerKind.SOUND
                            ? LyricsDocumentProcessor.currentSoundConfigId(context, snapshot)
                            : LyricsDocumentProcessor.meaningConfigId(context),
                    "", ""));
        }
        syncDocumentLayerFlags();
    }

    /**
     * Lands a lane's artifact on the session's layer state.
     *
     * <p>The document still carries the same values to consumers, so this changes nothing visible.
     * What it changes is where the truth lives: the session now holds each layer's artifact,
     * provenance, and status, which is what publication will read from once the callback is
     * replaced by the event stream. Composing the session back over the canonical document must
     * reproduce what the lanes wrote, so the two are compared and any divergence is counted.
     */
    private void adoptLayerArtifact(LayerKind layer, DerivedLayerArtifact artifact,
                                    com.eza.spicyex.lyrics.session.LayerFailure failure,
                                    LyricsDocument processed, int requestedGeneration) {
        if (session == null || processed != document || requestedGeneration != policy.generation()) return;
        LayerState state = session.layer(layer);
        session = session.withLayer(layer, state.settled(artifact, failure));
        syncDocumentLayerFlags();
    }

    /** Folds a lane's partial output in while it keeps working, leaving the layer running. */
    private void foldLayerDelta(LayerKind layer, DerivedLayerArtifact partial,
                                LyricsDocument processed, int requestedGeneration) {
        if (session == null || partial == null || processed != document
                || requestedGeneration != policy.generation()) {
            return;
        }
        session = session.withLayer(layer, session.layer(layer).withDelta(partial, LayerStatus.PROCESSING));
        syncDocumentLayerFlags();
    }

    /**
     * Keeps the legacy document's layer flags true to the session.
     *
     * <p>The lanes no longer write to the document, but they still read these flags to decide
     * whether they have work — so a Meaning-only refresh must not look like the Sound layer is
     * outstanding again. The session owns them now; the document is a projection target.
     */
    private void syncDocumentLayerFlags() {
        if (document == null || session == null) return;
        document.romanizationPending = session.sound.status == LayerStatus.PROCESSING;
        document.translationPending = session.meaning.status == LayerStatus.PROCESSING;
        document.processingPending = document.romanizationPending || document.translationPending;
        document.includesRomanization = session.sound.artifact != null && !session.sound.artifact.isEmpty();
        document.includesTranslation = session.meaning.artifact != null && !session.meaning.artifact.isEmpty();
    }

    private void publishProcessed(LyricsDocument processed, int requestedGeneration) {
        if (processed != document || requestedGeneration != policy.generation()) return;
        if (foreground != null) {
            foreground.copyUpcomingUpdates(this);
            return;
        }
        notifyDocument(snapshot(), processed);
    }

    Snapshot pollSnapshot(SpotifyTrack current, boolean playing, long position, double playbackRate) {
        return new Snapshot(current, policy.trackUri(), policy.generation(), status, loadingStage,
                playing, position, snapshotClock.getAsLong(), playbackRate);
    }

    private Snapshot snapshot() {
        boolean playing = foreground == null && track != null && hook != null && hook.isPlayerActuallyPlaying();
        long position = track == null || foreground != null || hook == null
                ? 0L : hook.readBestMeasuredProgressMs(track, playing);
        return new Snapshot(track, policy.trackUri(), policy.generation(), status, loadingStage,
                playing, position, snapshotClock.getAsLong(), track == null || foreground != null || hook == null
                        ? 0d : hook.readEffectivePlaybackRate(playing));
    }

    /** One failing surface must not starve the others or, on a posted update, crash Spotify. */
    private void notifyState(Snapshot snapshot) {
        for (SubscriptionRecord record : new ArrayList<>(subscriptions)) {
            if (!record.lifetime.isActive()) continue;
            try {
                record.listener.onSessionChanged(snapshot);
            } catch (RuntimeException failure) {
                Diagnostics.warn("LyricsSessionManager", "sessionListener", failure);
            }
        }
    }

    private void notifyDocument(Snapshot snapshot, LyricsDocument value) {
        if (subscriptions.isEmpty()) return;
        LyricsDocument published = publishedProjection(value);
        for (SubscriptionRecord record : new ArrayList<>(subscriptions)) {
            if (!record.lifetime.isActive()) continue;
            try {
                record.listener.onDocumentChanged(snapshot, LyricsDocument.copyOf(published));
            } catch (RuntimeException failure) {
                Diagnostics.warn("LyricsSessionManager", "documentListener", failure);
            }
        }
    }

    /**
     * What subscribers receive: derived text composed from the session's artifacts over the
     * canonical document, rather than read off the document the lanes wrote on.
     *
     * <p>Always returns a document the caller owns. The composer already builds a fresh projection,
     * so the common path costs one document instead of a compose plus a defensive copy; only the
     * fallback path copies. The fallback below returns the raw document if composition ever throws
     * — that would publish original lyrics without readings or translations, which is degraded but
     * honest, and {@code COMPOSED_PROJECTION_MISMATCH} records it.
     */
    private LyricsDocument publishedProjection(LyricsDocument value) {
        if (value == null) return null;
        if (orgAccessBlocked(value)) return null;
        if (com.eza.spicyex.lyrics.SpicyOrgPolicy.expires(value, System.currentTimeMillis())) return null;
        LyricsDocument composed;
        try {
            composed = session == null || canonicalSource == null ? LyricsDocument.copyOf(value)
                    : LegacyDocumentComposer.compose(canonicalSource, session);
            if (composed == null || composed.lines.size() != value.lines.size()) {
                composed = LyricsDocument.copyOf(value);
            }
        } catch (Throwable t) {
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.COMPOSED_PROJECTION_MISMATCH);
            composed = LyricsDocument.copyOf(value);
        }
        return composed;
    }

    private boolean orgAccessBlocked(LyricsDocument value) {
        return com.eza.spicyex.lyrics.SpicyOrgPolicy.isRestricted(value)
                && com.eza.spicyex.lyrics.catalog.SpicyOrgAccessState.isTerminated(context);
    }

    private List<RequestRecord> takeRequests(int generation) {
        List<RequestRecord> pending = new ArrayList<>();
        for (RequestRecord request : new ArrayList<>(requests)) {
            if (request.lifetime.isActive() && request.generation == generation
                    && request.lifetime.consume()) {
                requests.remove(request);
                pending.add(request);
            }
        }
        return pending;
    }

    private void cancelRequests() {
        for (RequestRecord request : new ArrayList<>(requests)) request.close();
    }

    private final class SubscriptionRecord implements SessionSubscription {
        final Listener listener;
        final LyricsSessionLifecycle.HandleState lifetime =
                new LyricsSessionLifecycle.HandleState();

        SubscriptionRecord(Listener listener) {
            this.listener = listener;
        }

        @Override public void close() {
            if (!lifetime.close()) return;
            subscriptions.remove(this);
        }
    }

    private final class DemandRecord implements PollingDemandLease {
        final LyricsSessionLifecycle.HandleState lifetime =
                new LyricsSessionLifecycle.HandleState();

        @Override public void close() {
            if (!lifetime.close()) return;
            if (policy.releasePollingDemand()) handler.removeCallbacks(poll);
        }
    }

    private final class RequestRecord implements LyricsRequest {
        final int generation;
        final NativeSpicyLyricsHook.LyricsResultCallback callback;
        final LyricsSessionLifecycle.HandleState lifetime =
                new LyricsSessionLifecycle.HandleState();

        RequestRecord(int generation, NativeSpicyLyricsHook.LyricsResultCallback callback) {
            this.generation = generation;
            this.callback = callback;
        }

        @Override public void close() {
            if (!lifetime.close()) return;
            requests.remove(this);
        }
    }
}
