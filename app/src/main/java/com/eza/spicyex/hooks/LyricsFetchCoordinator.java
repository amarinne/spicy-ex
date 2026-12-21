package com.eza.spicyex.hooks;

import static com.eza.spicyex.lyrics.LyricUtils.safe;
import static com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri;

import android.content.Context;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.providers.LyricsParser;
import com.eza.spicyex.lyrics.providers.LyricsRepository;
import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.lyrics.catalog.CatalogRequestIdentity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/** Owns parser/native-source setup and LyricsRepository construction for hook-hosted fetches. */
final class LyricsFetchCoordinator {
    private final OkHttpClient http;
    private final int processingVersion;
    private final LyricsParser lyricsParser;
    private final NativeLyricsSource nativeLyricsSource;
    private final Object inFlightLock = new Object();
    private final Map<String, InFlightFetch> inFlight = new HashMap<>();

    LyricsFetchCoordinator(
            OkHttpClient http,
            NativeLyricsSource.ContextProvider contextProvider,
            int processingVersion
    ) {
        this.http = http;
        this.processingVersion = processingVersion;
        lyricsParser = new LyricsParser(this::finalizeParsedDocument);
        nativeLyricsSource = new NativeLyricsSource(contextProvider, this::finalizeParsedDocument);
    }

    NativeLyricsSource nativeLyricsSource() {
        return nativeLyricsSource;
    }

    /** Retires any replayable provider operation for this track before an explicit source reload. */
    void invalidate(SpotifyTrack track) {
        String prefix = fetchTrackKey(track) + "|";
        synchronized (inFlightLock) {
            for (Map.Entry<String, InFlightFetch> entry : new ArrayList<>(inFlight.entrySet())) {
                if (!entry.getKey().startsWith(prefix)) continue;
                InFlightFetch operation = entry.getValue();
                inFlight.remove(entry.getKey());
                if (operation.expiry != null) operation.expiry.cancel(false);
                operation.callbacks.clear();
                operation.latest = null;
                if (operation.fetchFuture != null) operation.fetchFuture.cancel(false);
            }
        }
    }

    void fetchLyrics(
            Context context,
            SpotifyTrack track,
            int generation,
            com.eza.spicyex.lyrics.catalog.AcquisitionScope scope,
            boolean foreground,
            NativeSpicyLyricsHook.LyricsResultCallback callback
    ) {
        Diagnostics.event("lyrics_fetch", "request_started",
                Diagnostics.context("enabled", "true"));
        NativeSpicyLyricsHook.dbg(
                "fetchLyrics",
                "start generation=" + generation + " track=" + (track == null ? "null" : safe(track.uri))
        );
        SpotifyPlusConfig config = SpotifyPlusConfig.from(context);
        boolean sendToken = config.get(Settings.SEND_TOKEN);
        // M3: in-flight identity uses the non-secret token generation from the token store
        // (never the raw token, never a token-present boolean), so a fresh token generation
        // can never join an in-flight stale-token request. The snapshot binds the token text
        // to the generation used for the request and any later scoped invalidation.
        SpotifyTokenState.Authorized authorized = sendToken
                ? SpotifyTokenStore.authorization(System.currentTimeMillis())
                : null;
        String operationKey = fetchKey(track, sendToken, authorized)
                + "|scope=" + (scope == null ? "none" : scope.key())
                + "|spicyOrgEpoch=" + com.eza.spicyex.lyrics.catalog.SpicyOrgKeyStore.epoch(context)
                + "|orgAccessRevision=" + com.eza.spicyex.lyrics.catalog.SpicyOrgAccessState.revision(context);
        // The upgrade window follows Apple availability, never Spotify token presence: a
        // credential-free Apple request can still upgrade a native baseline, so a tokenless
        // fetch must stay open for it the same way a token-bound one does.
        boolean appleEnabled = scope != null && scope.allows(
                com.eza.spicyex.lyrics.CatalogSource.SourceId.APPLE);
        Subscriber subscriber = subscribe(operationKey,
                CatalogRequestIdentity.upgradeExpected(authorized != null, appleEnabled),
                foreground, callback);
        subscriber.deliverReplay();
        if (subscriber.joined) return;
        InFlightFetch operation = subscriber.operation;
        LyricsRepository repository = repository(operation);
        String accessToken = authorized == null ? "" : authorized.token();
        final boolean requestSendToken = sendToken;
        final String requestAccessToken = accessToken;
        int tokenGeneration = authorized == null ? TOKEN_GENERATION_NONE : authorized.generation();
        LyricsRepository.AuthRecovery authRecovery = authRecovery();
        attachFetchFuture(operation, NativeRuntime.LYRICS_IO.submit(() -> repository.fetchLyrics(
                context,
                track,
                generation,
                requestSendToken,
                requestAccessToken,
                tokenGeneration,
                authRecovery,
                scope,
                delivery(operation))));
    }

    /** One strict provider request shared by every picker/surface caller for this track. */
    void fetchCatalogSource(Context context, SpotifyTrack track, int generation,
                            com.eza.spicyex.lyrics.CatalogSource.SourceId source,
                            NativeSpicyLyricsHook.LyricsResultCallback callback) {
        fetchCatalogSource(context, track, generation, source, false, true, callback);
    }

    void fetchCatalogSource(Context context, SpotifyTrack track, int generation,
                            com.eza.spicyex.lyrics.CatalogSource.SourceId source,
                            boolean explicitAccessCheck, NativeSpicyLyricsHook.LyricsResultCallback callback) {
        fetchCatalogSource(context, track, generation, source, explicitAccessCheck, true, callback);
    }

    void fetchCatalogSource(Context context, SpotifyTrack track, int generation,
                            com.eza.spicyex.lyrics.CatalogSource.SourceId source,
                            boolean explicitAccessCheck, boolean foreground,
                            NativeSpicyLyricsHook.LyricsResultCallback callback) {
        com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source repositorySource =
                repositorySource(source);
        boolean karaokeOriginalLyrics = com.eza.spicyex.lyrics.catalog.CatalogPolicy.read(context)
                .karaokeOriginalLyrics;
        String bare = fetchTrackKey(track);
        String key = pickerKey(bare, source, karaokeOriginalLyrics);
        if (!key.isEmpty() && source == com.eza.spicyex.lyrics.CatalogSource.SourceId.SPICY_ORG) {
            key += "|spicyOrgEpoch=" + com.eza.spicyex.lyrics.catalog.SpicyOrgKeyStore.epoch(context)
                    + "|orgAccessRevision=" + com.eza.spicyex.lyrics.catalog.SpicyOrgAccessState.revision(context)
                    + "|accessCheck=" + explicitAccessCheck;
        }
        if (repositorySource == null || key.isEmpty() || callback == null) {
            if (callback != null) notifyError(callback, "Unknown lyrics source");
            return;
        }
        Subscriber subscriber = subscribe(key, false, foreground, callback);
        subscriber.deliverReplay();
        if (subscriber.joined) return;
        final InFlightFetch started = subscriber.operation;
        LyricsRepository repository = repository(started);
        LyricsRepository.ResultCallback resultCallback = delivery(started);
        attachFetchFuture(started, NativeRuntime.LYRICS_IO.submit(() -> {
                if (explicitAccessCheck && repositorySource
                        == com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.SPICY)
                    repository.fetchSpicyOrgAccessCheck(context, track, resultCallback);
                else repository.fetchSource(context, track, generation, repositorySource,
                        karaokeOriginalLyrics, resultCallback);
        }));
    }

    private LyricsRepository repository(InFlightFetch operation) {
        return new LyricsRepository(http, lyricsParser, nativeLyricsSource, NativeRuntime.LYRICS_IO,
                () -> operation.reportDiagnostics);
    }

    private LyricsRepository.ResultCallback delivery(InFlightFetch operation) {
        return new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) {
                deliverSuccess(operation, document);
            }

            @Override public void onError(String error) {
                deliverError(operation, error);
            }

            @Override public void onStage(String sourceName) {
                deliverStage(operation, sourceName);
            }
        };
    }

    private void attachFetchFuture(InFlightFetch operation, java.util.concurrent.Future<?> future) {
        boolean cancelNow;
        synchronized (inFlightLock) {
            if (inFlight.get(operation.key) != operation) {
                cancelNow = true;
            } else {
                operation.fetchFuture = future;
                cancelNow = false;
            }
        }
        if (cancelNow && future != null) {
            future.cancel(false);
        }
    }

    /** Registers a subscriber, replaying the last result when the operation already finished. */
    Subscriber subscribe(String key, boolean upgradeExpected, boolean foreground,
                         NativeSpicyLyricsHook.LyricsResultCallback callback) {
        InFlightFetch operation;
        OrderedSubscriber orderedReplay = null;
        boolean joined = false;
        synchronized (inFlightLock) {
            operation = inFlight.get(key);
            if (operation != null) {
                joined = true;
                LyricsDocument replay = operation.latest != null
                        ? LyricsDocument.copyOf(operation.latest) : null;
                String replayStage = replay == null ? operation.latestStage : null;
                if (replay != null || replayStage != null) {
                    orderedReplay = new OrderedSubscriber(callback, replay, replayStage);
                    operation.callbacks.add(orderedReplay);
                } else {
                    operation.callbacks.add(callback);
                }
            } else {
                operation = new InFlightFetch(key, upgradeExpected);
                operation.callbacks.add(callback);
                inFlight.put(key, operation);
            }
            if (foreground) operation.reportDiagnostics = true;
        }
        return new Subscriber(operation, orderedReplay, joined);
    }

    static final class Subscriber {
        final InFlightFetch operation;
        final OrderedSubscriber orderedReplay;
        final boolean joined;

        Subscriber(InFlightFetch operation, OrderedSubscriber orderedReplay, boolean joined) {
            this.operation = operation;
            this.orderedReplay = orderedReplay;
            this.joined = joined;
        }

        void deliverReplay() {
            if (orderedReplay != null) {
                orderedReplay.drain();
            }
        }
    }

    /**
     * Serializes a joined subscriber's initial replay against live events from LYRICS_IO so a
     * stale cache preview or stage can never be delivered after an upgraded document or error.
     */
    static final class OrderedSubscriber implements NativeSpicyLyricsHook.LyricsResultCallback {
        private enum EventKind {
            REPLAY_SUCCESS,
            REPLAY_STAGE,
            LIVE_SUCCESS,
            LIVE_STAGE,
            LIVE_ERROR
        }

        private static final class Event {
            final EventKind kind;
            final LyricsDocument document;
            final String text;

            Event(EventKind kind, LyricsDocument document, String text) {
                this.kind = kind;
                this.document = document;
                this.text = text;
            }
        }

        private final NativeSpicyLyricsHook.LyricsResultCallback delegate;
        private final java.util.ArrayDeque<Event> queue = new java.util.ArrayDeque<>();
        private boolean delivering;
        private boolean terminalDelivered;

        OrderedSubscriber(NativeSpicyLyricsHook.LyricsResultCallback delegate,
                          LyricsDocument replay, String replayStage) {
            this.delegate = delegate;
            if (replay != null) {
                queue.addLast(new Event(EventKind.REPLAY_SUCCESS, replay, null));
            } else if (replayStage != null) {
                queue.addLast(new Event(EventKind.REPLAY_STAGE, null, replayStage));
            }
        }

        @Override public void onSuccess(LyricsDocument document) {
            synchronized (queue) {
                if (terminalDelivered) return;
                dropUndeliveredReplays();
                queue.addLast(new Event(EventKind.LIVE_SUCCESS, document, null));
            }
            drain();
        }

        @Override public void onStage(String sourceName) {
            synchronized (queue) {
                if (terminalDelivered) return;
                dropUndeliveredReplayStages();
                queue.addLast(new Event(EventKind.LIVE_STAGE, null, sourceName));
            }
            drain();
        }

        @Override public void onError(String error) {
            synchronized (queue) {
                if (terminalDelivered) return;
                dropUndeliveredReplays();
                queue.addLast(new Event(EventKind.LIVE_ERROR, null, error));
            }
            drain();
        }

        private void dropUndeliveredReplays() {
            queue.removeIf(event -> event.kind == EventKind.REPLAY_SUCCESS
                    || event.kind == EventKind.REPLAY_STAGE);
        }

        private void dropUndeliveredReplayStages() {
            queue.removeIf(event -> event.kind == EventKind.REPLAY_STAGE);
        }

        void drain() {
            synchronized (queue) {
                if (delivering) return;
                delivering = true;
            }
            boolean finishedCleanly = false;
            try {
                while (true) {
                    Event next;
                    synchronized (queue) {
                        if (terminalDelivered) {
                            queue.clear();
                            delivering = false;
                            finishedCleanly = true;
                            return;
                        }
                        next = queue.pollFirst();
                        if (next == null) {
                            delivering = false;
                            finishedCleanly = true;
                            return;
                        }
                        if (next.kind == EventKind.LIVE_ERROR) {
                            terminalDelivered = true;
                        }
                    }
                    switch (next.kind) {
                        case REPLAY_SUCCESS:
                        case LIVE_SUCCESS:
                            notifySuccess(delegate, next.document);
                            break;
                        case REPLAY_STAGE:
                        case LIVE_STAGE:
                            notifyStage(delegate, next.text);
                            break;
                        case LIVE_ERROR:
                            notifyError(delegate, next.text);
                            break;
                    }
                }
            } finally {
                if (!finishedCleanly) {
                    synchronized (queue) {
                        delivering = false;
                    }
                }
            }
        }
    }

    static String pickerKey(String bareTrackId,
                            com.eza.spicyex.lyrics.CatalogSource.SourceId source,
                            boolean karaokeOriginalLyrics) {
        String base = CatalogRequestIdentity.key(bareTrackId, source, "picker-v1",
                CatalogRequestIdentity.authEpoch(source,
                        CatalogRequestIdentity.TOKEN_GENERATION_NONE));
        if (base.isEmpty()) return "";
        return base + (karaokeOriginalLyrics ? "|karaoke-original" : "|karaoke-verbatim");
    }

    static com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source repositorySource(
            com.eza.spicyex.lyrics.CatalogSource.SourceId source) {
        if (source == null) return null;
        switch (source) {
            case SPICY_ORG:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.SPICY;
            case APPLE:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.APPLE_MUSIC;
            case SPOTIFY_NATIVE:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.SPOTIFY;
            case AMLL:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.AMLL;
            case LRCLIB:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.LRCLIB;
            case QQ:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.QQ;
            case NETEASE:
                return com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences.Source.NETEASE;
            default:
                return null;
        }
    }

    private void deliverSuccess(InFlightFetch operation, LyricsDocument document) {
        Diagnostics.event("lyrics_fetch", "request_completed",
                Diagnostics.context("result", "success",
                        "provider", document == null ? "unknown" : document.provider,
                        "language", document == null ? "" : document.language,
                        "timingType", document == null ? "Unknown" : document.type));
        List<NativeSpicyLyricsHook.LyricsResultCallback> callbacks;
        synchronized (inFlightLock) {
            if (inFlight.get(operation.key) != operation) return;
            operation.latest = LyricsDocument.copyOf(document);
            callbacks = new ArrayList<>(operation.callbacks);
            boolean cachePreview = "spicy_api_cache".equals(document == null ? "" : document.fetchSource)
                    || "apple_music_cache".equals(document == null ? "" : document.fetchSource);
            boolean baselineUpgrade = document != null && document.fetchSource != null
                    && document.fetchSource.startsWith("spotify_native") && operation.latestWasBaseline == false;
            operation.latestWasBaseline = true;
            if ((!cachePreview && !baselineUpgrade) || !operation.networkUpgradeExpected) {
                inFlight.remove(operation.key);
                if (operation.expiry != null) operation.expiry.cancel(false);
                operation.callbacks.clear();
                operation.latest = null;
                if (operation.fetchFuture != null) operation.fetchFuture.cancel(false);
            } else if (operation.expiry == null) {
                operation.expiry = NativeRuntime.LYRICS_IO.schedule(
                        () -> expire(operation), 20L, TimeUnit.SECONDS);
            }
        }
        for (NativeSpicyLyricsHook.LyricsResultCallback callback : callbacks) {
            notifySuccess(callback, LyricsDocument.copyOf(document));
        }
    }

    private void deliverStage(InFlightFetch operation, String sourceName) {
        if (sourceName == null || sourceName.isEmpty()) return;
        List<NativeSpicyLyricsHook.LyricsResultCallback> callbacks;
        synchronized (inFlightLock) {
            if (inFlight.get(operation.key) != operation) return;
            operation.latestStage = sourceName;
            callbacks = new ArrayList<>(operation.callbacks);
        }
        for (NativeSpicyLyricsHook.LyricsResultCallback callback : callbacks) {
            notifyStage(callback, sourceName);
        }
    }

    private static void notifyStage(NativeSpicyLyricsHook.LyricsResultCallback callback,
                                    String sourceName) {
        try {
            callback.onStage(sourceName);
        } catch (Throwable ignored) {
        }
    }

    private void deliverError(InFlightFetch operation, String error) {
        Diagnostics.event("lyrics_fetch", "request_completed",
                Diagnostics.context("result", "error"));
        List<NativeSpicyLyricsHook.LyricsResultCallback> callbacks;
        synchronized (inFlightLock) {
            // Identity before removal: a replacement registered under the same key after an
            // invalidate must survive this stale error. Mirrors the deliverSuccess guard.
            if (inFlight.get(operation.key) != operation) return;
            inFlight.remove(operation.key);
            if (operation.expiry != null) operation.expiry.cancel(false);
            callbacks = new ArrayList<>(operation.callbacks);
            operation.callbacks.clear();
        }
        for (NativeSpicyLyricsHook.LyricsResultCallback callback : callbacks) notifyError(callback, error);
    }

    /** Host callbacks must not interrupt delivery to other subscribers or escape immediate replays. */
    private static void notifySuccess(NativeSpicyLyricsHook.LyricsResultCallback callback,
                                      LyricsDocument document) {
        try {
            callback.onSuccess(document);
        } catch (Throwable failure) {
            Diagnostics.warn("lyrics_fetch", "subscriber_success", failure);
        }
    }

    private static void notifyError(NativeSpicyLyricsHook.LyricsResultCallback callback, String error) {
        try {
            callback.onError(error);
        } catch (Throwable failure) {
            Diagnostics.warn("lyrics_fetch", "subscriber_error", failure);
        }
    }

    private void expire(InFlightFetch operation) {
        synchronized (inFlightLock) {
            if (inFlight.get(operation.key) == operation) inFlight.remove(operation.key);
            operation.callbacks.clear();
            operation.latest = null;
        }
    }

    /** Sentinel token generation for requests issued without a usable token; never a real generation. */
    private static final int TOKEN_GENERATION_NONE = -1;

    /**
     * M3 seam: tombstones exactly the generation used by the rejected request and returns the
     * replacement authorization only when a newer usable generation already exists. With no newer
     * generation the repository proceeds to native/LRCLIB fallback, so an auth failure cannot loop.
     */
    private LyricsRepository.AuthRecovery authRecovery() {
        return rejectedGeneration -> {
            Diagnostics.event("lyrics_fetch", "auth_rejected",
                    Diagnostics.context("tokenGeneration", String.valueOf(rejectedGeneration)));
            SpotifyTokenStore.invalidate(rejectedGeneration);
            SpotifyTokenState.Authorized candidate =
                    SpotifyTokenStore.authorization(System.currentTimeMillis());
            SpotifyTokenState.Authorized newer =
                    retryAuthorizationAfterRejection(candidate, rejectedGeneration);
            return newer == null
                    ? null
                    : LyricsRepository.Authorization.of(newer.token(), newer.generation());
        };
    }

    /** Pure guard: a replacement is usable only when its generation is strictly newer. */
    static SpotifyTokenState.Authorized retryAuthorizationAfterRejection(
            SpotifyTokenState.Authorized candidate, int rejectedGeneration) {
        if (candidate == null) return null;
        if (candidate.generation() <= rejectedGeneration) return null;
        return candidate;
    }

    /**
     * Non-secret in-flight identity: bare track ID plus the token generation actually bound to
     * the request (or {@code none} when no usable token is sent). Token text never participates.
     * Bare IDs standardize the key: callers pass full URIs and bare IDs interchangeably and
     * still coalesce onto one operation.
     */
    static String fetchKey(SpotifyTrack track, boolean sendToken, SpotifyTokenState.Authorized authorized) {
        String key = fetchTrackKey(track);
        boolean tokenUsable = sendToken && authorized != null;
        return key + "|tokenGen=" + (tokenUsable ? String.valueOf(authorized.generation()) : "none");
    }

    /** Bare track ID for in-flight keys, falling back to the raw URI when it has no track ID. */
    static String fetchTrackKey(SpotifyTrack track) {
        String uri = track == null ? "" : safe(track.uri);
        String bare = trackIdFromUri(uri);
        return bare.isEmpty() ? uri : bare;
    }

    private static final class InFlightFetch {
        final String key;
        final boolean networkUpgradeExpected;
        final List<NativeSpicyLyricsHook.LyricsResultCallback> callbacks = new ArrayList<>();
        volatile boolean reportDiagnostics;
        LyricsDocument latest;
        String latestStage;
        boolean latestWasBaseline;
        ScheduledFuture<?> expiry;
        volatile java.util.concurrent.Future<?> fetchFuture;

        InFlightFetch(String key, boolean networkUpgradeExpected) {
            this.key = key;
            this.networkUpgradeExpected = networkUpgradeExpected;
        }
    }

    private void finalizeParsedDocument(Context context, LyricsDocument doc) {
        LyricsDocumentProcessor.finalizeParsedDocument(context, doc, processingVersion);
    }
}
