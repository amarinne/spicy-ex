package com.eza.spicyex.hooks;

import static com.eza.spicyex.lyrics.LyricUtils.safe;

import android.app.Activity;
import android.app.Application;
import android.content.Context;

import com.eza.spicyex.BuildStamp;
import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.References;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.cache.CacheClearKind;
import com.eza.spicyex.lyrics.ai.AIPaidArtifactCache;

import com.eza.spicyex.xposed.platform.XpLog;
import com.eza.spicyex.xposed.platform.XpReflect;

/**
 * Native Spicy shell.
 *
 * Current alpha scope:
 * - mount Android-native renderer root in Spotify fullscreen lyrics activity,
 * - bridge Spotify track/progress/play state,
 * - fetch Spicy Lyrics API response with existing Spotify auth capture,
 * - render static/line/syllable payloads as native line-synced lyrics,
 * - show romanized secondary lines using Spicy fork processing ports.
 */
public class NativeSpicyLyricsHook extends SpotifyHook implements LyricsHost {
    static final String TAG = "[SpotifyPlusSpicy]";
    private static final String BUILD_CLUE = BuildStamp.CLUE;
    private static final boolean DEBUG_LOGGING = false;
    static volatile int fetchGeneration;
    private final Context applicationContext;
    private final NowPlayingInjector nowPlayingInjector = new NowPlayingInjector(this);
    private final LyricsActivityTakeoverHook activityTakeoverHook =
            new LyricsActivityTakeoverHook(this, nowPlayingInjector);
    private final PlaybackBridge playbackBridge = new PlaybackBridge();
    private final LyricsPipController pipController = new LyricsPipController(this);
    private final LyricsFetchCoordinator lyricsFetchCoordinator =
            new LyricsFetchCoordinator(
                    NativeRuntime.HTTP,
                    NativeSpicyLyricsHook::appContext,
                    NativeRuntime.GOOGLE_PROCESSING_VERSION
            );
    private final LyricsSessionManager lyricsSessionManager;
    private SpicyLyricBridgeCoordinator bridgeCoordinator;

    public NativeSpicyLyricsHook(Context context) {
        Context app = context.getApplicationContext();
        applicationContext = app != null ? app : context;
        lyricsSessionManager = new LyricsSessionManager(this, lyricsFetchCoordinator, applicationContext);
    }

    static void dbg(String function, String message) {
        if (!DEBUG_LOGGING) return;
        XpLog.log(TAG + " [" + BUILD_CLUE + "] " + function + "() " + safe(message));
    }

    static void dbgEnter(String function) {
        dbg(function, "enter");
    }

    @Override
    protected void hook() {
        Diagnostics.event("bootstrap", "hook_start",
                Diagnostics.context("process", Application.getProcessName()));
        dbg("hook", "native Spicy renderer hook enabled version=" + BuildStamp.FULL);
        installPart("capture", () -> new NativeLyricsCaptureHook(
                lpparm.classLoader(),
                symbols,
                lyricsFetchCoordinator.nativeLyricsSource(),
                this::getCurrentTrackSafely,
                applicationContext
        ).hook());
        installPart("playback", () -> playbackBridge.install(lpparm, symbols));
        installPart("takeover", activityTakeoverHook::hook);
        installPart("pip", () -> pipController.hook(lpparm.classLoader()));
        String processName = Application.getProcessName();
        XpLog.log(TAG + " bridge init package=" + lpparm.packageName()
                + " appProcess=" + processName);
        if (lpparm.packageName().equals(processName)) {
            // Transition B515 paid records before any AI lane can dispatch. This only opens local
            // storage; it performs no provider request and leaves the source XML untouched.
            AIPaidArtifactCache.prepare(applicationContext);
            lyricsSessionManager.start();
            new AutoPrototypePublisher(applicationContext, lyricsSessionManager).start();
            bridgeCoordinator = new SpicyLyricBridgeCoordinator(
                    lyricsSessionManager, applicationContext);
            bridgeCoordinator.start();
            // Debug builds only, and inert until the arm file exists. See AgentCommandChannel.
            AgentCommandChannel.start(this, applicationContext);
            ActivityResultBridge.install();
            Diagnostics.event("bootstrap", "hook_ready",
                    Diagnostics.context("result", "main_process"));
        } else {
            XpLog.log(TAG + " bridge skipped outside main Spotify process");
            Diagnostics.event("bootstrap", "hook_ready",
                    Diagnostics.context("result", "secondary_process"));
        }
    }

    /** One drifted Spotify symbol disables only its own part; the remaining hooks still install. */
    static boolean installPart(String part, Runnable install) {
        try {
            install.run();
            return true;
        } catch (Throwable throwable) {
            XpLog.log(TAG + " " + part + " hook failed: " + throwable);
            Diagnostics.event("bootstrap", "hook_part_failed", throwable,
                    Diagnostics.context("part", part));
            return false;
        }
    }

    public void markExplicitLyricsExit(Activity activity) {
        activityTakeoverHook.markExplicitLyricsExit(activity);
    }

    @Override
    public boolean openLyricsPip(Activity activity) {
        return pipController.openFromLyrics(activity);
    }

    @Override
    public boolean launchNativeLyricsFullscreen(Activity activity) {
        return activityTakeoverHook.launchNativeLyricsFullscreen(activity);
    }

    @Override
    public void markLyricsKeepAlive(Activity activity) {
        activityTakeoverHook.markLyricsActivityKeepWindow(activity);
    }

    private static Context appContext() {
        Activity activity = References.currentActivity();
        if (activity != null) return activity.getApplicationContext();
        try {
            Object app = XpReflect.callStaticMethod(
                    XpReflect.findClass("android.app.ActivityThread", null), "currentApplication");
            if (app instanceof Context) return ((Context) app).getApplicationContext();
        } catch (Throwable ignored) {
        }
        return null;
    }

    boolean isNativeSpicyEnabled(Activity activity) {
        return activityTakeoverHook.isNativeSpicyEnabled(activity);
    }

    public SpotifyTrack getCurrentTrackSafely() {
        dbgEnter("getCurrentTrackSafely");
        try {
            if (References.playerState == null || References.playerState.get() == null) return null;
            return References.getTrackTitle(lpparm.classLoader(), symbols);
        } catch (Throwable t) {
            XpLog.log(TAG + " track read failed: " + t);
            return null;
        }
    }

    @Override
    public boolean seekSpotifyTo(long positionMs) {
        return playbackBridge.seekSpotifyTo(positionMs);
    }

    @Override
    public boolean canSeek() {
        return playbackBridge.canSeek();
    }

    @Override
    public boolean togglePlayPause() {
        return playbackBridge.togglePlayPause();
    }

    @Override
    public String prefetchStatus() {
        return lyricsSessionManager.prefetchStatus();
    }

    @Override
    public boolean skipToNextTrack() {
        return playbackBridge.skipToNextTrack();
    }

    @Override
    public boolean skipToPreviousTrack() {
        return playbackBridge.skipToPreviousTrack();
    }

    @Override
    public boolean toggleSpotifySaved(String mode, com.eza.spicyex.SpotifyTrack expected) {
        return playbackBridge.toggleSpotifySaved(mode, expected, this::getCurrentTrackSafely);
    }

    public long readBestMeasuredProgressMs(SpotifyTrack track, boolean playing) {
        return playbackBridge.readBestMeasuredProgressMs(track, playing);
    }

    @Override
    public double readEffectivePlaybackRate(boolean playing) {
        return playbackBridge.readEffectivePlaybackRate(playing);
    }

    public boolean isPlayerActuallyPlaying() {
        return playbackBridge.isPlayerActuallyPlaying();
    }

    @Override
    public LyricsSessionManager.SessionSubscription subscribeLyricsSession(
            LyricsSessionManager.Listener listener) {
        return lyricsSessionManager.subscribe(listener);
    }

    @Override
    public LyricsSessionManager.LyricsRequest fetchLyrics(
            SpotifyTrack track, LyricsResultCallback callback) {
        return lyricsSessionManager.requestLyrics(track, callback);
    }

    @Override
    public void refreshLyricsLayer(com.eza.spicyex.lyrics.session.LayerKind layer) {
        lyricsSessionManager.refreshLayer(layer);
    }

    @Override
    public com.eza.spicyex.lyrics.ai.AiRequestStartResult requestAiLyricsLayer(
            com.eza.spicyex.lyrics.session.LayerKind layer) {
        return lyricsSessionManager.requestAiLayer(layer);
    }

    @Override
    public void restoreLyricsLayer(com.eza.spicyex.lyrics.session.LayerKind layer) {
        lyricsSessionManager.restoreLayer(layer);
    }

    @Override public void replayPaidLyricsLayer(com.eza.spicyex.lyrics.session.LayerKind layer,
                                               LyricsHost.CatalogActionCallback callback) {
        lyricsSessionManager.replayPaidLayer(layer, callback);
    }

    @Override public void paidLyricsStatus(LyricsHost.CatalogActionCallback callback) {
        lyricsSessionManager.paidStatus(callback);
    }

    @Override public void paidLyricsEntries(LyricsHost.CatalogActionCallback callback) {
        lyricsSessionManager.paidEntries(callback);
    }

    @Override public void forgetPaidLyricsEntry(String entryKey, LyricsHost.CatalogActionCallback callback) {
        lyricsSessionManager.forgetPaidEntry(entryKey, callback);
    }

    @Override public void replaySavedMeaning(String candidateId, LyricsHost.CatalogActionCallback callback) {
        lyricsSessionManager.replaySavedMeaning(candidateId, callback);
    }

    @Override
    public void clearLyricsCache(CacheClearKind kind) {
        lyricsSessionManager.clearCache(kind);
    }

    @Override
    public void loadCatalogPickerRows(CatalogPickerRowsCallback callback) {
        lyricsSessionManager.pickerRows(callback);
    }

    @Override
    public String catalogTrackUri() {
        return lyricsSessionManager.catalogTrackUri();
    }

    @Override
    public boolean catalogFetchInFlight() {
        return lyricsSessionManager.catalogFetchInFlight();
    }

    @Override
    public LyricsSessionManager.PollingDemandLease acquireLyricsPollingDemand() {
        return lyricsSessionManager.acquirePollingDemand();
    }

    @Override
    public void importLocalLyrics(String expectedTrackUri, android.net.Uri file, CatalogActionCallback callback) {
        lyricsSessionManager.importLocalLyrics(expectedTrackUri, file, callback);
    }

    @Override
    public void selectCatalogCandidate(String candidateId, CatalogActionCallback callback) {
        lyricsSessionManager.selectCatalogCandidate(candidateId, callback);
    }

    @Override
    public void resetCatalogToAuto(CatalogActionCallback callback) {
        lyricsSessionManager.resetCatalogToAuto(callback);
    }

    @Override
    public void refreshCatalogSource(
            com.eza.spicyex.lyrics.CatalogSource.SourceId sourceId,
            CatalogActionCallback callback) {
        lyricsSessionManager.refreshCatalogSource(sourceId, callback);
    }

    @Override
    public void checkOtherCatalogSources(CatalogActionCallback callback) {
        lyricsSessionManager.checkOtherCatalogSources(callback);
    }

    @Override
    public void refreshAllCatalogSourcesInOrder(CatalogActionCallback callback) {
        lyricsSessionManager.refreshAllCatalogSourcesInOrder(callback);
    }

    @Override
    public void rejectCatalogCandidate(String candidateId, CatalogActionCallback callback) {
        lyricsSessionManager.rejectCatalogCandidate(candidateId, callback);
    }

    @Override
    public void removeCatalogCandidate(String candidateId, CatalogActionCallback callback) {
        lyricsSessionManager.removeCatalogCandidate(candidateId, callback);
    }

    @Override
    public void deleteCatalogTrack(CatalogActionCallback callback) {
        lyricsSessionManager.deleteCatalogTrack(callback);
    }

    @Override
    public void reconcileLyricsSources() {
        lyricsSessionManager.reconcileSources();
    }


    interface LyricsResultCallback {
        void onSuccess(LyricsDocument document);
        void onError(String error);
        default void onStage(String sourceName) {}
    }

}
