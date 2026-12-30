package com.eza.spicyex.auto;

import android.content.ComponentName;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Display;
import com.eza.spicyex.lyrics.render.LyricsInk;
import com.eza.spicyex.xposed.platform.XpHooks;
import com.eza.spicyex.xposed.platform.XpLog;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Supplies native AndroidView content inside the discovered Compose slots. */
public final class AndroidAutoPrototype {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<WeakReference<AutoLyricsView>> canvases = new ArrayList<>();
    private static final AutoStateKeys stateKeys = new AutoStateKeys();
    private static final AutoSurfaceReadiness surfaceReadiness = new AutoSurfaceReadiness();
    private static volatile AutoCompositionRecovery weatherBootstrap;
    private static final List<WeakReference<Object>> scopes = new ArrayList<>();
    private static boolean lastReady, lastWeather, lastSpotify, lastEnabled, lastFullReady, lastPlayerReady;
    private static boolean lastCardTakeoverActive;
    private static final AutoCardTakeover cardTakeover = new AutoCardTakeover();
    private static volatile boolean cardBodyInstalled, dockHookInstalled, dockPriorityGatesWired;
    private static volatile Object notTakeoverDockLd;
    private static volatile boolean lastDockPromoted;
    private static volatile Field[] railWidgetLambdaObjFields = new Field[0];
    private static volatile AutoCardTakeover.RailOrientation observedRailOrientation =
            AutoCardTakeover.RailOrientation.UNKNOWN;
    private static volatile boolean observedHeroLayout;
    private static volatile Object[] dockPreemptionConditions = new Object[0];
    private static volatile Method dockLiveDataGetValue, dockLiveDataSetValue;
    private static volatile Method dockVertWidgetFlag, dockVertWidgetAllFlag;
    private static volatile long cardBodyCalls, primaryTargetSuppressed, dockPriorityGatesRewritten;
    private static volatile long cardTakeoverEnterTaps, cardTakeoverExitTaps;
    private static final AutoLyricsView.TakeoverTapHandler cardTakeoverTapHandler =
            AndroidAutoPrototype::handleCardTakeoverTap;
    private static final AutoArtworkRelease artworkRelease = new AutoArtworkRelease();
    private static final AutoResponseCredit.Window creditWindow = new AutoResponseCredit.Window();
    private static float nativeAlpha = 1f;
    private static final Runnable releaseFrame = () -> refresh();
    private static boolean takeover;
    private static int lastDisplaySettings = -1;
    private static final AutoPrototypePolicy.PlaybackHold playbackHold = new AutoPrototypePolicy.PlaybackHold();
    private static volatile Bundle state;
    private static volatile boolean enabled;
    private static final AutoMediaModels mediaModels = new AutoMediaModels();
    private static volatile Bundle hostStatus = new Bundle();
    private static AndroidAutoResolver.Results symbols = new AndroidAutoResolver.Results();
    private static final AutoHookInstallation installation = new AutoHookInstallation();
    private static volatile boolean sharedCoreInstalled, compactInstalled, fullInstalled, symbolCacheHit;
    private static volatile boolean modernWeatherInstalled, legacyWeatherInstalled;
    private static volatile String cachedHookInstallation = "{}";
    private static volatile String cachedResolverDiagnostics = "{}";
    private static long lastDiagnosticsAtMs;
    private static String cachedSurfaceMetrics = "[]";
    private static String cachedRenderMetrics;
    private static String lastReportedTarget = "none";
    private static String lastReportedSize = "";
    private static int lastReportedViewIdentity;
    private static int lastCanvasCount = -1;
    private static AutoCompactPlacement.SlotMode lastReportedCompactMode = AutoCompactPlacement.SlotMode.NONE;
    private static LyricsInk lastReportedInk;
    private static String cachedThemeInk = "null";
    private static long modernWeatherCalls, legacyWeatherCalls, modernWeatherEmissions, legacyWeatherEmissions;
    private static long modernWeatherErrors, legacyWeatherErrors;
    private static String lastWeatherError = "";
    private static boolean started;
    private static int weatherCallersDeoptimized;
    private static long weatherCalls, mediaCalls, contentCalls, artSuppressed;
    private static volatile long connectionWeatherEmissions, connectionWeatherObserved;
    private static volatile WeakReference<Object> observedWeatherScope = new WeakReference<>(null);
    private static long weatherReadySinceMs;
    private static long weatherDispatchCalls;
    private static boolean weatherInstalled, weatherDeoptimized;
    private static final List<WeakReference<Object>> weatherOwners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile long installCompletedAtMs, firstWeatherCallAtMs, firstWeatherDispatchAtMs;
    private static volatile Object weatherFactory, playerFactory, playerMetaFactory, playerCardFactory, fullFactory, update, lyricSlot, lyricTextSlot, lyricMetadataSlot, emptySlot, unit;
    private static volatile LyricsInk weatherInk, compactInk, fullInk;
    private static volatile AutoCompactPlacement.SlotMode compactOwnedMode = AutoCompactPlacement.SlotMode.NONE;
    private static volatile AutoPrototypePolicy.FullOwnedSurface fullOwnedSurface =
            AutoPrototypePolicy.FullOwnedSurface.NONE;
    private static volatile boolean fullSurfaceObserved;
    private static volatile float compactCardWidthDp, compactCardHeightDp;
    private static volatile int compactCardIdentity, connectionGeneration;
    private static volatile boolean dashboardCardsObserved, weatherCardSeenInList;
    private static volatile long connectionWeatherDispatched, connectionOtherCardDispatched;
    private static Object weatherSizeObserver, weatherObserverCheck;
    private static AutoWeatherSizeObserver weatherObserverAttachment;
    private static long weatherSizeErrors;
    private static String lastWeatherSizeError = "";
    private static Object compactInteraction;
    private static Object compactHorizontalAlignment;
    private static float compactWidth;
    private static float fullContentHeightDp;
    private static final ThreadLocal<Boolean> compactFocusDepth = new ThreadLocal<>();
    private static final ThreadLocal<Integer> badgeDepth = new ThreadLocal<>();
    private static final AutoFullBadgeOwnership fullBadgeOwnership = new AutoFullBadgeOwnership();
    private static long fullOwnedBadgeCalls;
    private static final ThreadLocal<Integer> fullMetadataDepth = new ThreadLocal<>();
    private static final ThreadLocal<Integer> fullMetadataReplaced = new ThreadLocal<>();
    private static int explicitBadgeId;
    private static long badgesSuppressed, fullBadgeCalls, fullBadgeMatches, songInfoSuppressed;
    private static long progressSuppressed, thumbnailsSuppressed, navigationSuppressed;
    private static final long FRAME_INTERVAL_MS = 32L;

    public static synchronized void install(Context context, ClassLoader loader) {
        if (started || !android.app.Application.getProcessName().endsWith(":projection")) return;
        started = true;
        int temperatureId = context.getResources().getIdentifier("temperature_unavailable", "string", context.getPackageName());
        explicitBadgeId = context.getResources().getIdentifier("gs_explicit_fill1_vd_theme_24", "drawable", context.getPackageName());
        java.io.File cacheFile = AutoSymbolCache.cacheFile(context);
        String cacheIdentity = AutoSymbolCache.identity(context, temperatureId, explicitBadgeId);
        // Warm startup: re-hydrate validated symbols synchronously in Application.attach so every
        // hook (including weatherFactory) is live before the host composes its first dashboard frame.
        long cacheStarted = android.os.SystemClock.elapsedRealtime();
        AndroidAutoResolver.Results cached = AndroidAutoResolver.loadCached(cacheFile, cacheIdentity, loader);
        if (cached != null) {
            symbolCacheHit = true;
            symbols = cached;
            XpLog.log("[SpicyAuto] symbol cache hit in "
                    + (android.os.SystemClock.elapsedRealtime() - cacheStarted) + "ms");
            installResolvedStages(context);
            return;
        }
        // Cold startup (first launch after a Gearhead or resolver update): scan off the main thread
        // and persist validated symbols so subsequent launches take the synchronous warm path.
        new Thread(() -> {
            symbols = AndroidAutoResolver.resolve(context.getApplicationInfo().sourceDir, loader,
                    temperatureId, explicitBadgeId, cacheFile, cacheIdentity,
                    AndroidAutoPrototype::installEarlyHooks);
            installResolvedStages(context);
        }, "SpicyAutoDiscovery").start();
    }

    private static void installResolvedStages(Context context) {
        cachedResolverDiagnostics = symbols.diagnostics.toString();
        XpLog.log("[SpicyAuto] discovery " + cachedResolverDiagnostics);
        sharedCoreInstalled = installStage("shared-core", () -> {
            if (symbols.androidViewEmitter == null || symbols.androidViewNoOp == null
                    || symbols.emptyModifier == null || symbols.currentScope == null
                    || symbols.markScopeUsed == null || symbols.invalidateScope == null
                    || symbols.mediaComposeEntry == null || symbols.mediaModelDump == null
                    || symbols.mediaObservableRead == null || symbols.mediaModelGetters.length == 0)
                throw new IllegalStateException("Shared Compose/Spotify owner prerequisites unresolved");
            Class<?> function = symbols.androidViewEmitter.getParameterTypes()[0];
            Method invoke = function.getMethod("invoke", Object.class);
            unit = invoke.invoke(symbols.androidViewNoOp, new Object[]{null});
            weatherFactory = factory(function, "weather");
            playerFactory = factory(function, "player");
            playerMetaFactory = factory(function, AutoSurfaceFit.TARGET_PLAYER_META);
            playerCardFactory = factory(function, AutoSurfaceFit.TARGET_PLAYER_CARD);
            fullFactory = factory(function, "player-full");
            update = callback(function, args -> {
                AutoLyricsView view = (AutoLyricsView) args[0];
                applySurfaceInkAndGeometry(view);
                Bundle s = state;
                if (wantsLyrics()) view.update(s);
                return unit;
            });
            XpHooks.hook(symbols.mediaComposeEntry, "auto:media-owner", p -> {
                Object scope = rememberScope(p.args[p.args.length - 4]);
                mediaCalls++;
                Object model = findMediaModel(p.args);
                boolean selected = p.args.length > 5 && p.args[5] != null;
                mediaModels.onComposeEnter(model, selected, scope);
            }, p -> mediaModels.onComposeExit());
        });
        if (sharedCoreInstalled) {
            // On warm starts, sharedCoreInstalled and weatherFactory are already live right here,
            // so installing weather immediately captures the very first native frame directly.
            if (!weatherInstalled) installWeatherEarly(symbols);
            installStage("navigation", () -> {
                    if (symbols.dashboardCardsRead == null || symbols.dashboardLayout == null) throw new IllegalStateException("navigation unresolved");
                    XpHooks.hookBefore(symbols.dashboardLayout, "auto:dashboard-layout", p -> {
                        rememberWeatherOwner(p.args[6]);
                        rememberScope(p.args[6]);
                    });
                    XpHooks.hookAfter(symbols.dashboardCardsRead, "auto:navigation-suggestions", p -> {
                        if (!(p.getResult() instanceof List)) return;
                        List<?> original = (List<?>) p.getResult();
                        // The reader is a shared List getter; only dashboard card lists say whether weather is shown.
                        if (symbols.weatherCard != null && symbols.dashboardCardPayloadField != null
                                && AutoDashboardCards.isCardList(original, symbols.dashboardCardPayloadField.getType())) {
                            dashboardCardsObserved = true;
                            weatherCardSeenInList = original.contains(symbols.weatherCard);
                        }
                        if (!enabled) return;
                        List<?> filtered = AutoDashboardCards.withoutSuggestion(original, symbols.navigationSuggestionCard);
                        if (filtered != original) { navigationSuppressed++; p.setResult(filtered); }
                    });
                });
                installStage("full-owner", () -> {
                    if (symbols.fullMediaDispatcher == null) throw new IllegalStateException("full-owner unresolved");
                    XpHooks.hookBefore(symbols.fullMediaDispatcher, "auto:full-owner", p -> {
                        fullSurfaceObserved = true;
                        float height = (Float) p.args[1];
                        if (height != fullContentHeightDp) surfaceReadiness.layoutChanged("player-full");
                        fullContentHeightDp = height;
                        rememberScope(p.args[4]);
                    });
                });
                installStage("full-progress", () -> {
                    if (symbols.fullMediaProgress == null) throw new IllegalStateException("full-progress unresolved");
                    XpHooks.hookBefore(symbols.fullMediaProgress, "auto:short-progress", p -> {
                        rememberScope(p.args[2]);
                        if (fullInstalled && AutoPrototypePolicy.suppressFullProgress(fullReady(), isSpotifySelected(), fullContentHeightDp)) {
                            progressSuppressed++;
                            p.setResult(null);
                        }
                    });
                });
                installStage("full-metadata", () -> {
                    if (symbols.fullMediaContent.length == 0) throw new IllegalStateException("full-metadata unresolved");
                    for (Method method : symbols.fullMediaContent) XpHooks.hook(method, "auto:full-badge-scope", p -> {
                        fullSurfaceObserved = true;
                        Object composer = p.args[p.args.length - 2];
                        rememberScope(composer);
                        if (AutoPrototypePolicy.suppressFullSongInfo(fullInstalled && fullReady(),
                                isSpotifySelected(), AutoDisplaySettings.extraLine(state))) {
                            // The extra line takes the whole media body. Replacing its parent
                            // removes the artwork and the native title/artist row together.
                            fullOwnedSurface = AutoPrototypePolicy.FullOwnedSurface.CONTENT;
                            refreshComposeInk(composer, true, "player-full");
                            emit(fullFactory, symbols.fillContentModifier.invoke(null,
                                    p.args[1] == null ? symbols.emptyModifier : p.args[1], 1.0f), composer);
                            songInfoSuppressed++;
                            contentCalls++;
                            Integer replaced = fullMetadataReplaced.get();
                            fullMetadataReplaced.set(replaced == null ? 1 : replaced + 1);
                            p.setResult(null);
                            return;
                        }
                        if (AutoPrototypePolicy.shouldFadeRestoringFullContent(
                                fullInstalled, fullReady(), isSpotifySelected(), nativeAlpha, fullOwnedSurface)) {
                            p.args[1] = nativeFadeModifier(p.args[1]);
                            p.args[3] = ((Integer) p.args[3]) & ~AutoPrototypePolicy.composeChangedMask(1);
                        }
                        Integer depth = fullMetadataDepth.get(); fullMetadataDepth.set(depth == null ? 1 : depth + 1);
                    }, p -> {
                        Integer replaced = fullMetadataReplaced.get();
                        if (replaced != null) {
                            if (replaced <= 1) fullMetadataReplaced.remove(); else fullMetadataReplaced.set(replaced - 1);
                            return;
                        }
                        Integer depth = fullMetadataDepth.get();
                        if (depth == null || depth <= 1) fullMetadataDepth.remove(); else fullMetadataDepth.set(depth - 1);
                    });
                });
                installStage("full-badge", () -> {
                    if (symbols.fullBadgePainter == null || symbols.fullBadgeDrawable == null) throw new IllegalStateException("full-badge unresolved");
                    XpHooks.hook(symbols.fullBadgePainter, "auto:full-badge-observe", p -> {
                        fullBadgeCalls++;
                        if (isExplicitIcon(symbols.fullBadgeIcon.get(p.thisObject))) {
                            fullBadgeMatches++; rememberScope(p.args[1]);
                        }
                        // Ownership persists when the inline child recomposes outside its metadata parent.
                        boolean owned = fullBadgeOwnership.enter(p.thisObject, fullMetadataDepth.get() != null, badgeDepth.get() != null);
                        if (owned) fullOwnedBadgeCalls++;
                    }, p -> fullBadgeOwnership.exit());
                    XpHooks.hookAfter(symbols.fullBadgeDrawable, "auto:full-explicit-drawable", p -> {
                        if (fullBadgeOwnership.suppress(fullInstalled && fullReady(), isSpotifySelected())
                                && isExplicitIcon(p.args[1])) {
                            badgesSuppressed++;
                            p.setResult(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                        }
                    });
                });
                installStage("compact-badge", () -> {
                    if (explicitBadgeId == 0) throw new IllegalStateException("compact-badge unresolved");
                    if (symbols.mediaBadgeContent != null && symbols.mediaBadgeListRead != null && symbols.mediaBadgeTextScope != null) {
                        XpHooks.hook(symbols.mediaBadgeContent, "auto:badge-scope", p -> {
                            if (!symbols.mediaBadgeTextScope.isInstance(p.args[0])) return;
                            Object scope = rememberScope(p.args[1]);
                            if (!mediaModels.isCardSpotify(scope, null, AndroidAutoPrototype::isSpotifyModel)) return;
                            Integer depth = badgeDepth.get();
                            badgeDepth.set(depth == null ? 1 : depth + 1);
                        }, p -> {
                            if (!symbols.mediaBadgeTextScope.isInstance(p.args[0])) return;
                            Integer depth = badgeDepth.get();
                            if (depth == null) return;
                            if (depth <= 1) badgeDepth.remove(); else badgeDepth.set(depth - 1);
                        });
                        XpHooks.hookAfter(symbols.mediaBadgeListRead, "auto:explicit-badge", p -> {
                            if (!compactInstalled || badgeDepth.get() == null || !AutoPrototypePolicy.suppressCompactBadge(surfaceReady("player"), isSpotifySelected(), weatherVisible(), isArtworkSlotOwned()) || !(p.getResult() instanceof List)) return;
                            List<?> original = (List<?>) p.getResult();
                            List<?> filtered = AutoMetadataBadges.withoutExplicit(original, explicitBadgeId);
                            if (filtered != original) { badgesSuppressed++; p.setResult(filtered); }
                        });
                        return;
                    }
                    // The compact composable signature changes between host releases. The
                    // metadata badge producer is the stable source of the same transient list.
                    if (symbols.explicitBadgeProducer == null) throw new IllegalStateException("compact-badge unresolved");
                    XpHooks.hookAfter(symbols.explicitBadgeProducer, "auto:explicit-badge-producer", p -> {
                        if (!compactInstalled || !AutoPrototypePolicy.suppressCompactBadge(surfaceReady("player"), isSpotifySelected(), weatherVisible(), isArtworkSlotOwned()) || !(p.getResult() instanceof List)) return;
                        List<?> original = (List<?>) p.getResult();
                        List<?> filtered = AutoMetadataBadges.withoutExplicit(original, explicitBadgeId);
                        if (filtered != original) { badgesSuppressed++; p.setResult(filtered); }
                    });
                });
                fullInstalled = installStage("full-slot", () -> {
                    if (symbols.fullMediaArtwork.length == 0 || symbols.fillContentModifier == null)
                        throw new IllegalStateException("Full-player slot unresolved");
                    Class<?> modifierType = symbols.fillContentModifier.getReturnType();
                    for (Method method : symbols.fullMediaArtwork) {
                        int modifierIndex = AutoPrototypePolicy.fullArtworkModifierIndex(
                                method.getParameterTypes(), modifierType);
                        int changedIndex = method.getParameterCount() - 1;
                        XpHooks.hookBefore(method, "auto:full-art", p -> {
                            fullSurfaceObserved = true;
                            Object composer = p.args[p.args.length - 2];
                            rememberScope(composer);
                            if (!fullInstalled || !isSpotifySelected()) return;
                            if (!fullReady()) {
                                if (AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                                        fullInstalled, false, true, nativeAlpha, fullOwnedSurface, modifierIndex)) {
                                    p.args[modifierIndex] = nativeFadeModifier(p.args[modifierIndex]);
                                    p.args[changedIndex] = ((Integer) p.args[changedIndex])
                                            & ~AutoPrototypePolicy.composeChangedMask(modifierIndex);
                                }
                                return;
                            }
                            fullOwnedSurface = AutoPrototypePolicy.FullOwnedSurface.ARTWORK;
                            artSuppressed++; contentCalls++;
                            refreshComposeInk(composer, true, "player-full");
                            emit(fullFactory, symbols.fillContentModifier.invoke(null, symbols.emptyModifier, 1.0f), composer);
                            p.setResult(null);
                        });
                    }
                });
                installStage("compact-thumbnail", () -> {
                    if (symbols.mediaThumbnail == null) throw new IllegalStateException("compact-thumbnail unresolved");
                    XpHooks.hookBefore(symbols.mediaThumbnail, "auto:compact-thumbnail", p -> {
                        Object scope = rememberScope(p.args[3]);
                        boolean cardSpotify = mediaModels.isCardSpotify(scope, null, AndroidAutoPrototype::isSpotifyModel);
                        if (!compactInstalled || !AutoPrototypePolicy.suppressCompactThumbnail(
                                surfaceReady("player"), cardSpotify, weatherVisible(), isArtworkSlotOwned())) return;
                        // Low-height cards keep a separate 32dp thumbnail beside native metadata.
                        thumbnailsSuppressed++;
                        p.setResult(null);
                    });
                });
                compactInstalled = installStage("compact-slot", () -> {
                    boolean hasHorizontalAlignment = symbols.mediaContentSlot != null
                            && AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(symbols.mediaContentSlot.getParameterCount());
                    int textContainerParams = symbols.mediaTextContainer != null
                            ? symbols.mediaTextContainer.getParameterCount() : 0;
                    if (symbols.mediaContentSlot == null || symbols.mediaTextContainer == null
                            || (textContainerParams != 15 && textContainerParams != 16)
                            || symbols.mediaWrapHeightModifier == null || symbols.fillContentModifier == null
                            || symbols.columnWeightModifier == null || symbols.zeroMediaPadding == null
                            || symbols.mediaTextAlignment == null
                            || (hasHorizontalAlignment && symbols.mediaHorizontalAlignment == null))
                        throw new IllegalStateException("Compact-player slot unresolved");
                    int composerIndex = AndroidAutoResolver.mediaContentSlotComposerIndex(symbols.mediaContentSlot);
                    int changed0Index = composerIndex + 1;
                    int changed1Index = composerIndex + 2;
                    int defaultMaskIndex = composerIndex + 3;
                    int textContainerComposerIndex = textContainerParams - 4;
                    int textContainerChanged0Index = textContainerParams - 3;
                    int textContainerDefaultMaskIndex = textContainerParams - 1;
                    Class<?> slotType = symbols.mediaContentSlot.getParameterTypes()[0];
                    emptySlot = callback(slotType, args -> unit);
                    lyricTextSlot = callback(slotType, args -> {
                        // A Column measures ordinary children with unbounded height. Native
                        // weight allocates its finite remaining height to this lyric child.
                        Object fill = symbols.fillContentModifier.invoke(null, symbols.emptyModifier, 1.0f);
                        emit(playerFactory, symbols.columnWeightModifier.invoke(null, fill, 1.0f, true), args[1]);
                        return unit;
                    });
                    lyricMetadataSlot = callback(slotType, args -> {
                        // Replace only the bounded title/artist metadata region while preserving
                        // outer album art, seekbar, and transport controls. With mediaWrapHeightModifier
                        // bounded (unbounded=false), fillMaxSize(1f) keeps finite box constraints so
                        // AndroidView never collapses to padding.
                        refreshComposeInk(args[1], false, AutoSurfaceFit.TARGET_PLAYER_META);
                        Object fill = symbols.fillContentModifier.invoke(null, symbols.emptyModifier, 1.0f);
                        emit(playerMetaFactory, fill, args[1]);
                        return unit;
                    });
                    lyricSlot = callback(slotType, args -> {
                        // Reuse native metadata focus inside the bounded artwork space.
                        refreshComposeInk(args[1], false, "player");
                        Object horizontalAlignment = compactHorizontalAlignment != null
                                ? compactHorizontalAlignment : symbols.mediaHorizontalAlignment;
                        Object fill = symbols.fillContentModifier.invoke(null, symbols.emptyModifier, 1.0f);
                        symbols.mediaTextContainer.invoke(null, AndroidAutoResolver.mediaTextContainerArgs(
                                textContainerParams, lyricTextSlot, emptySlot, compactInteraction, compactWidth,
                                fill, symbols.zeroMediaPadding, horizontalAlignment,
                                symbols.mediaTextAlignment, args[1]));
                        return unit;
                    });
                    XpHooks.hook(symbols.mediaTextContainer, "auto:metadata-space", p -> {
                        if (p.args[0] == emptySlot && p.args[1] == emptySlot) {
                            p.setResult(null);
                            return;
                        }
                        if (p.args[0] == lyricTextSlot || p.args[0] == lyricMetadataSlot) {
                            compactFocusDepth.set(true);
                            return;
                        }
                        if (AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                                compactInstalled, surfaceReady(AutoSurfaceFit.TARGET_PLAYER_META),
                                weatherVisible(), nativeAlpha, compactOwnedMode)) {
                            Object scope = rememberScope(p.args[textContainerComposerIndex]);
                            if (mediaModels.isCardSpotify(scope, p.args[2], AndroidAutoPrototype::isSpotifyModel)) {
                                // Fade only the bounded metadata container (param 4) so restored
                                // title/artist fades in without fading album art or controls.
                                p.args[4] = nativeFadeModifier(p.args[4]);
                                p.args[textContainerChanged0Index] = ((Integer) p.args[textContainerChanged0Index])
                                        & ~AutoPrototypePolicy.composeChangedMask(4);
                                p.args[textContainerDefaultMaskIndex] =
                                        ((Integer) p.args[textContainerDefaultMaskIndex]) & ~16;
                            }
                        }
                    }, p -> {
                        if (p.args[0] == lyricTextSlot || p.args[0] == lyricMetadataSlot) compactFocusDepth.remove();
                    });
                    XpHooks.hookBefore(symbols.mediaWrapHeightModifier, "auto:bounded-metadata-focus", p -> {
                        // Native text permits unlimited height. The lyric focus wrapper must
                        // keep the parent region's maximum height so lyrics fill it cleanly.
                        if (compactFocusDepth.get() != null) p.args[2] = false;
                    });
                    XpHooks.hookBefore(symbols.mediaContentSlot, "auto:content-slot", p -> {
                        Object composer = p.args[composerIndex];
                        Object scope = rememberScope(composer);
                        // Multi-card Cielo pagers compose non-Spotify cards alongside Spotify; keep
                        // their geometry, ownership, and native slots completely untouched.
                        if (!mediaModels.isCardSpotify(scope, p.args[3], AndroidAutoPrototype::isSpotifyModel)) {
                            return;
                        }
                        float width = (Float) p.args[5];
                        if (width != compactWidth) {
                            surfaceReadiness.layoutChanged("player");
                            surfaceReadiness.layoutChanged(AutoSurfaceFit.TARGET_PLAYER_META);
                        }
                        compactWidth = width;
                        long cardSizeBits = (Long) p.args[4];
                        float cardW = AutoCompactPlacement.widthDp(cardSizeBits);
                        float cardH = AutoCompactPlacement.heightDp(cardSizeBits);
                        compactCardWidthDp = cardW;
                        compactCardHeightDp = cardH;
                        compactCardIdentity = System.identityHashCode(p.args[3]);
                        int defaultMask = (Integer) p.args[defaultMaskIndex];
                        boolean flagZ2 = (defaultMask & 16384) != 0 || Boolean.TRUE.equals(p.args[14]);
                        boolean flagZ3 = (defaultMask & 32768) == 0 && Boolean.TRUE.equals(p.args[15]);
                        boolean hasNativeArt = p.args[2] != null;
                        float wideThreshold = symbols.mediaContentSlot.getParameterCount() >= 24
                                ? AutoCompactPlacement.WIDE_THRESHOLD_18_3_DP
                                : AutoCompactPlacement.WIDE_THRESHOLD_PRE_18_3_DP;
                        AutoCompactPlacement.SlotMode mode = AutoCompactPlacement.chooseSlotMode(
                                hasNativeArt, cardW, cardH, wideThreshold, flagZ2, flagZ3);
                        String target = mode == AutoCompactPlacement.SlotMode.METADATA_SLOT
                                ? AutoSurfaceFit.TARGET_PLAYER_META : "player";
                        if (!Float.isNaN(cardW) && !Float.isNaN(cardH) && cardW > 0f && cardH > 0f) {
                            surfaceReadiness.geometryChanged(target, mode.name(), compactCardIdentity,
                                    Math.round(cardW), Math.round(cardH), connectionGeneration);
                        }
                        boolean targetReady = surfaceReady(target);
                        boolean weatherShown = weatherVisible();
                        if (AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                                compactInstalled, targetReady, weatherShown, nativeAlpha, mode, compactOwnedMode)) {
                            p.args[12] = nativeFadeModifier(p.args[12]);
                            p.args[changed1Index] = ((Integer) p.args[changed1Index])
                                    & ~AutoPrototypePolicy.composeChangedMask(12);
                            p.args[defaultMaskIndex] = defaultMask & ~4096;
                        }
                        if (!compactInstalled || !targetReady || weatherShown) {
                            if (!artworkRelease.running() || weatherShown) {
                                compactOwnedMode = AutoCompactPlacement.SlotMode.NONE;
                            }
                            return;
                        }
                        contentCalls++;
                        compactInteraction = p.args[3];
                        if (hasHorizontalAlignment) {
                            Object alignment = p.args[17];
                            compactHorizontalAlignment = alignment != null ? alignment : symbols.mediaHorizontalAlignment;
                        }
                        if (mode == AutoCompactPlacement.SlotMode.METADATA_SLOT) {
                            compactOwnedMode = AutoCompactPlacement.SlotMode.METADATA_SLOT;
                            // Preserve slot 2 (album art), seekbar, and controls; replace only
                            // the bounded metadata title/artist callbacks.
                            p.args[0] = lyricMetadataSlot;
                            p.args[1] = emptySlot;
                            p.args[changed0Index] = ((Integer) p.args[changed0Index]) & ~0x3e;
                            return;
                        }
                        compactOwnedMode = AutoCompactPlacement.SlotMode.ARTWORK_SLOT;
                        // Use the native weighted artwork space. The text-only branch is
                        // measured with unbounded height and collapses an AndroidView to padding.
                        p.args[0] = emptySlot;
                        p.args[1] = emptySlot;
                        p.args[2] = lyricSlot;
                        p.args[changed0Index] = ((Integer) p.args[changed0Index]) & ~0x3fe;
                    });
                });
                if (!dockHookInstalled) {
                    installDockRailHook(symbols);
                }
                cardBodyInstalled = installStage("card-body", () -> {
                    if (symbols.mediaCardBodies.length < 3 || symbols.mediaPrimaryTarget == null
                            || symbols.fillContentModifier == null) {
                        throw new IllegalStateException("Media card body takeover unresolved");
                    }
                    for (Method bodyMethod : symbols.mediaCardBodies) {
                        int bodyComposerIndex = bodyMethod.getParameterCount() - 5;
                        XpHooks.hookBefore(bodyMethod, "auto:card-body", p -> {
                            Object composer = p.args[bodyComposerIndex];
                            Object scope = rememberScope(composer);
                            if (!mediaModels.isCardSpotify(scope, p.args[3], AndroidAutoPrototype::isSpotifyModel)) {
                                return;
                            }
                            long cardSizeBits = (Long) p.args[4];
                            float cardW = AutoCompactPlacement.widthDp(cardSizeBits);
                            float cardH = AutoCompactPlacement.heightDp(cardSizeBits);
                            compactCardWidthDp = cardW;
                            compactCardHeightDp = cardH;
                            compactWidth = (Float) p.args[5];
                            compactCardIdentity = System.identityHashCode(p.args[3]);
                            if (!Float.isNaN(cardW) && !Float.isNaN(cardH) && cardW > 0f && cardH > 0f) {
                                surfaceReadiness.geometryChanged(AutoSurfaceFit.TARGET_PLAYER_CARD, "PLAYER_CARD",
                                        compactCardIdentity, Math.round(cardW), Math.round(cardH), connectionGeneration);
                            }
                            if (!effectiveCardTakeoverActive(true)) return;
                            cardBodyCalls++;
                            contentCalls++;
                            refreshComposeInk(composer, false, AutoSurfaceFit.TARGET_PLAYER_CARD);
                            emit(playerCardFactory, symbols.fillContentModifier.invoke(null, symbols.emptyModifier, 1.0f), composer);
                            p.setResult(null);
                        });
                    }
                    XpHooks.hookBefore(symbols.mediaPrimaryTarget, "auto:card-primary-target", p -> {
                        Object composer = p.args[5];
                        Object scope = rememberScope(composer);
                        if (!mediaModels.isCardSpotify(scope, p.args[2], AndroidAutoPrototype::isSpotifyModel)) {
                            return;
                        }
                        if (!effectiveCardTakeoverActive(true)) return;
                        primaryTargetSuppressed++;
                        p.setResult(null);
                    });
                });
            }
            installCompletedAtMs = android.os.SystemClock.elapsedRealtime();
            if (symbols.compositionSlots != null && sharedCoreInstalled
                    && "installed".equals(installation.error("weather-modern"))) {
                AutoCompositionRecovery bootstrap = new AutoCompositionRecovery(
                        symbols.compositionTables, symbols.compositionSlots, symbols.invalidateScope);
                // Owners observed before the bootstrap existed still deserve one refresh.
                // Populate before volatile publication, then re-drain in case UI added one in the gap.
                for (WeakReference<Object> ref : weatherOwners) bootstrap.remember(ref.get());
                weatherBootstrap = bootstrap;
                for (WeakReference<Object> ref : weatherOwners) bootstrap.remember(ref.get());
                weatherOwners.clear();
            }
            XpLog.log("[SpicyAuto] install complete after "
                    + (installCompletedAtMs - android.os.Process.getStartElapsedRealtime()) + "ms"
                    + " cache=" + (symbolCacheHit ? "hit" : "miss"));
            if (!sharedCoreInstalled || (!weatherInstalled && !compactInstalled && !fullInstalled)) return;
            AutoPrototypeClient client = new AutoPrototypeClient(context);
            java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
                    task -> new Thread(task, "SpicyAutoHost"));
            DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            DisplayManager.DisplayListener connection = new DisplayManager.DisplayListener() {
                private java.util.concurrent.ScheduledFuture<?> polling;
                private volatile int generation;
                private final AutoProjectionSession projection = new AutoProjectionSession();
                private void changed() {
                    java.util.Set<Integer> present = new java.util.HashSet<>(), on = new java.util.HashSet<>();
                    for (Display display : displays.getDisplays()) {
                        if (display.getDisplayId() <= 0) continue;
                        present.add(display.getDisplayId());
                        if (display.getState() == Display.STATE_ON) on.add(display.getDisplayId());
                    }
                    AutoProjectionSession.Change change = projection.update(present, on);
                    if (change == AutoProjectionSession.Change.NONE) return;
                    // A first start keeps the rail: its hook may have seen the dock already.
                    if (change == AutoProjectionSession.Change.ENDED
                            || change == AutoProjectionSession.Change.REPLACED) forgetCar();
                    stopPolling();
                    if (on.isEmpty()) return;
                    onConnection();
                    int version = ++generation;
                    polling = worker.scheduleWithFixedDelay(() -> poll(version), 0, 100, TimeUnit.MILLISECONDS);
                }
                private void stopPolling() {
                    if (polling == null) return;
                    ++generation;
                    polling.cancel(false);
                    polling = null;
                    worker.execute(() -> {
                        try { client.callIfConnected("host", new Bundle()); }
                        catch (android.os.RemoteException ignored) { }
                        finally { client.close(); }
                    });
                    enabled = false; state = null;
                    syncDockPromotion(false);
                    refresh();
                }
                private void poll(int version) {
                    if (version != generation) return;
                    try {
                        Bundle status = new Bundle(hostStatus);
                        status.putBoolean("connected", true);
                        client.call("host", status);
                        Bundle reply = client.call("state", null);
                        Bundle next = reply == null ? null : reply.getBundle("state");
                        if (next != null) next.putBoolean("stress", reply.getBoolean("stress"));
                        main.post(() -> {
                            if (version != generation) return;
                            enabled = reply != null && reply.getBoolean("enabled");
                            state = next;
                            refresh();
                        });
                    } catch (Throwable error) { main.post(() -> {
                        if (version != generation) return;
                        enabled = false; state = null;
                        cardTakeover.onDisconnect();
                        syncDockPromotion(false);
                        refresh();
                    }); }
                }
                @Override public void onDisplayAdded(int id) { changed(); }
                @Override public void onDisplayChanged(int id) { changed(); }
                @Override public void onDisplayRemoved(int id) { changed(); }
            };
            main.post(() -> {
                displays.registerDisplayListener(connection, main);
                connection.onDisplayChanged(Display.DEFAULT_DISPLAY);
            });
    }

    private static void installEarlyHooks(AndroidAutoResolver.Results resolved) {
        if (resolved == null) return;
        if (!dockHookInstalled && resolved.railWidgetPriorityBuilder != null) {
            installDockRailHook(resolved);
        }
        installWeatherEarly(resolved);
    }

    private static synchronized void installDockRailHook(AndroidAutoResolver.Results resolved) {
        if (dockHookInstalled) return;
        dockHookInstalled = installStage("dock-rail-widget", () -> {
            if (resolved == null || resolved.railWidgetVmClass == null || resolved.railWidgetPriorityBuilder == null
                    || resolved.railWidgetBuilderClass == null || resolved.railWidgetBuilderListField == null
                    || resolved.railWidgetPairClass == null || resolved.railWidgetPairCtor == null
                    || resolved.railWidgetPairFirst == null || resolved.railWidgetPairSecond == null
                    || resolved.railWidgetMutableLiveDataCtor == null || resolved.liveDataGetValue == null
                    || resolved.liveDataSetValue == null || resolved.liveDataBooleanAnd == null
                    || resolved.railWidgetTypeInactive == null || resolved.railWidgetTypeMedia == null
                    || resolved.railHorizEntry == null || resolved.railVertEntry == null
                    || resolved.railHeroLayoutField == null || resolved.vertRailWidgetFlagGetter == null
                    || resolved.vertRailWidgetAllFlagGetter == null) {
                throw new IllegalStateException("RailWidget priority gate or rail render check unresolved");
            }
            notTakeoverDockLd = resolved.railWidgetMutableLiveDataCtor.newInstance(Boolean.TRUE);
            dockLiveDataGetValue = resolved.liveDataGetValue;
            dockLiveDataSetValue = resolved.liveDataSetValue;
            dockVertWidgetFlag = resolved.vertRailWidgetFlagGetter;
            dockVertWidgetAllFlag = resolved.vertRailWidgetAllFlagGetter;
            lastDockPromoted = false;
            List<Field> objFields = new ArrayList<>();
            for (Field f : resolved.railWidgetPriorityBuilder.getDeclaringClass().getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == Object.class) {
                    f.setAccessible(true);
                    objFields.add(f);
                }
            }
            if (objFields.isEmpty()) {
                throw new IllegalStateException("RailWidget priority lambda has no captured fields");
            }
            railWidgetLambdaObjFields = objFields.toArray(new Field[0]);
            // Hook ONLY the upstream priority-builder lambda and read-only rail-entry observers
            // (zero overlap with AA Patch's RailWidgetVM.<init>, uiStateField, horizRailWidgetRender,
            // vertRailWidgetRender, or verticalRailWidgetFlagGetter). Flag getters are called read-only.
            XpHooks.hookAfter(resolved.railWidgetPriorityBuilder, "auto:dock-rail-priority", p -> {
                if (p.thisObject == null || p.args == null || p.args.length < 1
                        || !resolved.railWidgetBuilderClass.isInstance(p.args[0])) {
                    return;
                }
                boolean isRailWidgetVm = false;
                for (Field field : railWidgetLambdaObjFields) {
                    if (resolved.railWidgetVmClass.isInstance(field.get(p.thisObject))) {
                        isRailWidgetVm = true;
                        break;
                    }
                }
                if (!isRailWidgetVm) return;
                Object rawList = resolved.railWidgetBuilderListField.get(p.args[0]);
                if (!(rawList instanceof List)) return;
                @SuppressWarnings("unchecked")
                List<Object> rules = (List<Object>) rawList;
                List<Object> preemption = new ArrayList<>();
                int wrapped = AutoCardTakeover.rewriteInactivePriorityRules(
                        rules,
                        resolved.railWidgetPairClass,
                        resolved.railWidgetPairFirst,
                        resolved.railWidgetPairSecond,
                        resolved.railWidgetPairCtor,
                        resolved.liveDataGetValue,
                        resolved.liveDataBooleanAnd,
                        resolved.railWidgetTypeInactive,
                        resolved.railWidgetTypeMedia,
                        notTakeoverDockLd,
                        preemption);
                if (wrapped > 0) {
                    dockPriorityGatesRewritten += wrapped;
                }
                if (wrapped >= AutoCardTakeover.REQUIRED_INACTIVE_RULES) {
                    dockPriorityGatesWired = true;
                    dockPreemptionConditions = preemption.toArray(new Object[0]);
                    XpLog.log("[SpicyAuto] dock rail priority gate wired wrapped=" + wrapped
                            + " preemption=" + preemption.size());
                } else if (wrapped > 0) {
                    XpLog.log("[SpicyAuto] dock rail priority gate incomplete wrapped=" + wrapped);
                }
            });
            XpHooks.hookBefore(resolved.railHorizEntry, "auto:dock-rail-horiz", p -> {
                boolean changed = observedRailOrientation != AutoCardTakeover.RailOrientation.HORIZONTAL
                        || observedHeroLayout;
                observedRailOrientation = AutoCardTakeover.RailOrientation.HORIZONTAL;
                observedHeroLayout = false;
                if (changed) main.post(AndroidAutoPrototype::refresh);
            });
            XpHooks.hookBefore(resolved.railVertEntry, "auto:dock-rail-vert", p -> {
                boolean hero = false;
                if (p.args != null && p.args.length > 2 && p.args[2] != null) {
                    try {
                        hero = resolved.railHeroLayoutField.getBoolean(p.args[2]);
                    } catch (Throwable ignored) { }
                }
                boolean changed = observedRailOrientation != AutoCardTakeover.RailOrientation.VERTICAL
                        || observedHeroLayout != hero;
                observedRailOrientation = AutoCardTakeover.RailOrientation.VERTICAL;
                observedHeroLayout = hero;
                if (changed) main.post(AndroidAutoPrototype::refresh);
            });
        });
    }

    /**
     * Hook and deoptimize the weather entry as soon as its own symbols resolve. The native card
     * can compose during the remaining multi-family scan; every second of that window is a
     * window where the host draws weather itself and the module never sees it.
     */
    private static void installWeatherEarly(AndroidAutoResolver.Results resolved) {
        if (resolved == null || !resolved.weatherMapped() || resolved.weatherRenderer == null) return;
        if (!weatherInstalled) {
            weatherInstalled = installStage("weather-modern",
                    () -> installWeatherSlot(resolved.weatherRenderer, 2, "auto:weather-slot"));
            if (!weatherInstalled) return;
            if (resolved.legacyWeatherRenderer != null) installStage("weather-legacy",
                    () -> installWeatherSlot(resolved.legacyWeatherRenderer, 4, "auto:legacy-weather-slot"));
            // A dispatcher call without a renderer call proves the entry is bypassed rather
            // than merely late; both counters appear in the provider status.
            if (resolved.dashboardDispatcher != null) XpHooks.hookBefore(resolved.dashboardDispatcher,
                    "auto:weather-dispatch", p -> {
                        weatherDispatchCalls++;
                        if (resolved.dashboardCardPayloadField != null && resolved.weatherCard != null && p.args[0] != null) {
                            try {
                                Object card = resolved.dashboardCardPayloadField.get(p.args[0]);
                                if (card == resolved.weatherCard) connectionWeatherDispatched++;
                                else if (card != null) connectionOtherCardDispatched++;
                            } catch (Throwable ignored) { }
                        }
                        if (firstWeatherDispatchAtMs != 0) return;
                        firstWeatherDispatchAtMs = android.os.SystemClock.elapsedRealtime();
                        XpLog.log("[SpicyAuto] first weather dispatch after "
                                + (firstWeatherDispatchAtMs - android.os.Process.getStartElapsedRealtime()) + "ms");
                    });
        }
        deoptimizeWeatherCallers(resolved);
    }

    /** Run only after the hook exists: compiled direct and restart calls must land in it. */
    private static void deoptimizeWeatherCallers(AndroidAutoResolver.Results resolved) {
        if (weatherDeoptimized) return;
        weatherDeoptimized = true;
        for (Method caller : resolved.weatherCallers) {
            try {
                if (XpHooks.deoptimize(caller)) weatherCallersDeoptimized++;
                else XpLog.log("[SpicyAuto] weather caller deoptimization rejected " + caller);
            } catch (Throwable error) {
                XpLog.log("[SpicyAuto] weather caller deoptimization failed " + error);
            }
        }
        XpLog.log("[SpicyAuto] weather callers deoptimized " + weatherCallersDeoptimized
                + "/" + resolved.weatherCallers.length);
    }

    /**
     * Remember compositions that can own the native weather subtree. Media and full-player
     * composers are excluded: invalidating them only recomposes unrelated content.
     */
    private static void rememberWeatherOwner(Object composer) {
        if (composer == null) return;
        AutoCompositionRecovery bootstrap = weatherBootstrap;
        if (bootstrap != null) { bootstrap.remember(composer); return; }
        weatherOwners.removeIf(ref -> ref.get() == null);
        for (WeakReference<Object> ref : weatherOwners) if (ref.get() == composer) return;
        if (weatherOwners.size() < 8) weatherOwners.add(new WeakReference<>(composer));
    }

    private static boolean installStage(String role, AutoHookInstallation.Action action) {
        boolean installed = installation.attempt(role, action);
        cachedHookInstallation = installation.summary();
        if ("weather-modern".equals(role)) modernWeatherInstalled = installed;
        else if ("weather-legacy".equals(role)) legacyWeatherInstalled = installed;
        if (!installed) XpLog.log("[SpicyAuto] install " + role + " failed " + installation.error(role));
        return installed;
    }

    private static void installWeatherSlot(Method renderer, int composerIndex, String id) {
        boolean legacy = composerIndex == 4;
        XpHooks.hookBefore(renderer, id, p -> {
            if (firstWeatherCallAtMs == 0) {
                firstWeatherCallAtMs = android.os.SystemClock.elapsedRealtime();
                XpLog.log("[SpicyAuto] first weather call after "
                        + (firstWeatherCallAtMs - android.os.Process.getStartElapsedRealtime()) + "ms");
            }
            weatherCalls++;
            if (legacy) legacyWeatherCalls++; else modernWeatherCalls++;
            try {
                rememberWeatherOwner(p.args[composerIndex]);
                // On cold startup the weather hook can install before the shared Compose core
                // finishes resolving. Until sharedCoreInstalled is live, let the native card draw.
                if (!sharedCoreInstalled || weatherFactory == null || update == null) return;
                Object scope = rememberScope(p.args[composerIndex]);
                if (scope != null) {
                    observedWeatherScope = new WeakReference<>(scope);
                    connectionWeatherObserved++;
                }
                if (symbols.weatherSizeModifier != null) {
                    if (weatherSizeObserver == null) {
                        weatherObserverAttachment = new AutoWeatherSizeObserver(symbols.weatherModifierAll,
                                symbols.weatherSizeModifier, symbols.weatherObserverCallback);
                        Class<?> function = symbols.androidViewEmitter.getParameterTypes()[0];
                        weatherSizeObserver = callback(function, args -> {
                            try {
                                long size = symbols.weatherSizeValue.getLong(args[0]);
                                if (surfaceReadiness.measured("weather", (int) (size >> 32), (int) size))
                                    main.post(() -> { refresh(); recompose(); });
                            } catch (Throwable error) {
                                weatherSizeErrors++;
                                lastWeatherSizeError = AutoHookInstallation.describe(error);
                            }
                            return unit;
                        });
                        weatherObserverCheck = callback(function, args ->
                                weatherObserverAttachment.isOtherElement(args[0], weatherSizeObserver));
                    }
                    // Native restart closures retain this modifier. Inspect the whole chain before appending.
                    p.args[0] = weatherObserverAttachment.attach(
                            p.args[0] == null ? symbols.emptyModifier : p.args[0], weatherSizeObserver, weatherObserverCheck);
                    p.args[p.args.length - 1] = ((Integer) p.args[p.args.length - 1]) & ~14;
                }
                if (!surfaceReady("weather")) {
                    if (nativeAlpha < 1f && isSpotifySelected()) {
                        p.args[0] = nativeFadeModifier(p.args[0]);
                        p.args[p.args.length - 1] = ((Integer) p.args[p.args.length - 1])
                                & ~AutoPrototypePolicy.composeChangedMask(0);
                    }
                    return;
                }
                refreshComposeInk(p.args[composerIndex], false, "weather");
                emit(weatherFactory, p.args[0], p.args[composerIndex]);
                if (legacy) legacyWeatherEmissions++; else modernWeatherEmissions++;
                connectionWeatherEmissions++;
                p.setResult(null);
            } catch (Throwable error) {
                if (legacy) legacyWeatherErrors++; else modernWeatherErrors++;
                lastWeatherError = id + ": " + AutoHookInstallation.describe(error);
                throw error; // The protective hook chain preserves native fallback.
            }
        });
    }

    private static boolean isExplicitIcon(Object carIcon) throws ReflectiveOperationException {
        Object icon = carIcon == null ? null : symbols.carIconRead.invoke(carIcon);
        if (icon == null) return false;
        try {
            return explicitBadgeId == (Integer) symbols.iconResourceId.invoke(icon)
                    && "com.google.android.projection.gearhead".equals(symbols.iconResourcePackage.invoke(icon));
        } catch (java.lang.reflect.InvocationTargetException ignored) { return false; }
    }

    private interface Function { Object call(Object[] args) throws Throwable; }
    private static Object callback(Class<?> type, Function function) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if ("invoke".equals(method.getName())) return function.call(args);
            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
            if ("equals".equals(method.getName())) return proxy == args[0];
            if ("toString".equals(method.getName())) return "SpicyAutoContent";
            return null;
        });
    }
    private static Object factory(Class<?> function, String target) {
        return callback(function, args -> {
            AutoLyricsView view = new AutoLyricsView((Context) args[0]);
            view.setTag(target);
            view.setLayoutParams(new android.view.ViewGroup.LayoutParams(-1, -1));
            applySurfaceInkAndGeometry(view);
            canvases.add(new WeakReference<>(view));
            Bundle s = state;
            if (s != null) view.update(s);
            return view;
        });
    }
    private static void refreshComposeInk(Object composer, boolean preferTemplate, String target) {
        LyricsInk ink = AutoThemeReader.readInk(composer, preferTemplate, symbols);
        if (ink == null) return;
        if ("weather".equals(target)) weatherInk = ink;
        else if ("player-full".equals(target)) fullInk = ink;
        else compactInk = ink;
    }
    private static void applySurfaceInkAndGeometry(AutoLyricsView view) {
        if (view == null) return;
        Object tag = view.getTag();
        LyricsInk ink = "weather".equals(tag) ? weatherInk
                : "player-full".equals(tag) ? fullInk : compactInk;
        if (ink != null) view.setThemeInk(ink);
        if (AutoSurfaceFit.TARGET_PLAYER_META.equals(tag) && compactCardWidthDp > 0f) {
            view.setCardWidthDp(compactCardWidthDp);
        }
        view.setCardTakeoverHandler(cardTakeoverHooksReady(), cardTakeoverTapHandler);
    }

    private static boolean readStaticBooleanFlag(Method getter) {
        if (getter == null) return false;
        try {
            return Boolean.TRUE.equals(getter.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean dockCanRenderWidget() {
        Method f1 = dockVertWidgetFlag;
        Method f2 = dockVertWidgetAllFlag;
        if (!dockHookInstalled || f1 == null || f2 == null) return false;
        AutoCardTakeover.RailOrientation orientation = observedRailOrientation;
        if (orientation == AutoCardTakeover.RailOrientation.HORIZONTAL) {
            return AutoCardTakeover.canDockRenderWidget(orientation, false, false, false, true);
        }
        if (orientation != AutoCardTakeover.RailOrientation.VERTICAL) {
            return false;
        }
        return AutoCardTakeover.canDockRenderWidget(
                orientation,
                readStaticBooleanFlag(f1),
                readStaticBooleanFlag(f2),
                observedHeroLayout,
                true);
    }

    private static boolean dockPreemptedByHigherPriority() {
        return AutoCardTakeover.isAnyConditionTrue(dockPreemptionConditions, dockLiveDataGetValue);
    }

    private static boolean dockGateLive() {
        return dockHookInstalled
                && notTakeoverDockLd != null
                && dockPriorityGatesWired
                && dockCanRenderWidget();
    }

    private static boolean cardTakeoverHooksReady() {
        return dockGateLive() && cardBodyInstalled;
    }

    /**
     * Whether dock mini-player promotion ({@code notTakeoverDockLd = false}) should stay active.
     * Deliberately excludes {@link #dockPreemptedByHigherPriority()} so Gearhead's switchMap chain
     * keeps observing {@code IN_CALL}/{@code NAVIGATION} LiveDatas during preemption and resumes
     * takeover once the call or navigation alert ends (Gearhead natively ranks calls and nav above
     * media).
     */
    private static boolean effectiveDockPromotionActive(boolean isCardSpotify) {
        Bundle s = state;
        boolean hasSynced = s != null && s.getBoolean("hasSyncedLyrics");
        boolean cardFitAllowed = surfaceReadiness.allows(
                AutoSurfaceFit.TARGET_PLAYER_CARD, stateKeys.of(s));
        return cardTakeover.isEffectiveActive(hasSynced, isCardSpotify, wantsLyrics(),
                weatherVisible(), dockGateLive(), cardBodyInstalled, cardFitAllowed);
    }

    private static boolean effectiveCardTakeoverActive(boolean isCardSpotify) {
        return effectiveDockPromotionActive(isCardSpotify) && !dockPreemptedByHigherPriority();
    }

    private static void syncDockPromotion(boolean promote) {
        Object ld = notTakeoverDockLd;
        Method setVal = dockLiveDataSetValue != null ? dockLiveDataSetValue : symbols.liveDataSetValue;
        if (!dockHookInstalled || ld == null || setVal == null) {
            lastDockPromoted = false;
            return;
        }
        if (promote == lastDockPromoted) return;
        lastDockPromoted = promote;
        Runnable apply = () -> {
            try {
                setVal.invoke(ld, Boolean.valueOf(!promote));
            } catch (Throwable error) {
                XpLog.log("[SpicyAuto] dock promotion LiveData update failed: " + error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run();
        else main.post(apply);
    }

    private static void handleCardTakeoverTap(AutoLyricsView view) {
        if (view == null) return;
        String target = String.valueOf(view.getTag());
        boolean changed;
        if (AutoCardTakeover.canTapToExit(target)) {
            changed = cardTakeover.onCardCanvasTap();
            if (changed) cardTakeoverExitTaps++;
        } else {
            changed = cardTakeover.onCompactLyricTap(
                    view.isDisplayingSyncedLyric(),
                    dockGateLive(),
                    cardBodyInstalled);
            if (changed) cardTakeoverEnterTaps++;
        }
        if (changed) {
            refresh();
            recompose();
        }
    }
    private static boolean isArtworkSlotOwned() {
        return compactOwnedMode == AutoCompactPlacement.SlotMode.ARTWORK_SLOT;
    }
    private static boolean weatherCardAbsent() {
        return AutoPrototypePolicy.weatherCardAbsent(connectionWeatherObserved > 0 || connectionWeatherDispatched > 0,
                dashboardCardsObserved, weatherCardSeenInList, connectionOtherCardDispatched > 0);
    }
    private static void emit(Object factory, Object modifier, Object composer) throws Exception {
        symbols.androidViewEmitter.invoke(null, factory, modifier == null ? symbols.emptyModifier : modifier, update, composer, 0, 0);
    }
    private static Object rememberScope(Object composer) throws Exception {
        Object scope = symbols.currentScope.invoke(composer);
        if (scope == null) return null;
        symbols.markScopeUsed.invoke(scope);
        AutoPrototypePolicy.rememberWeak(scopes, scope);
        return scope;
    }
    private static void recompose() {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            Object scope = scopes.get(i).get();
            if (scope == null) { scopes.remove(i); continue; }
            try { symbols.invalidateScope.invoke(scope); }
            catch (ReflectiveOperationException error) { XpLog.log("[SpicyAuto] invalidation failed " + error); }
        }
    }
    /** The car left: the next one may have another dock, and takeover is a per-drive choice. */
    private static void forgetCar() {
        cardTakeover.onDisconnect();
        observedRailOrientation = AutoCardTakeover.RailOrientation.UNKNOWN;
        observedHeroLayout = false;
    }
    /** A car display that lit up, new or returning, starts a fresh, bounded recovery chance. */
    private static void onConnection() {
        connectionGeneration++;
        connectionWeatherEmissions = 0;
        connectionWeatherObserved = 0;
        connectionWeatherDispatched = 0;
        connectionOtherCardDispatched = 0;
        dashboardCardsObserved = false;
        weatherCardSeenInList = false;
        compactOwnedMode = AutoCompactPlacement.SlotMode.NONE;
        fullOwnedSurface = AutoPrototypePolicy.FullOwnedSurface.NONE;
        fullSurfaceObserved = false;
        syncDockPromotion(false);
        lastCardTakeoverActive = false;
        lastDiagnosticsAtMs = 0;
        observedWeatherScope = new WeakReference<>(null);
        weatherReadySinceMs = 0;
        mediaModels.prune();
        surfaceReadiness.connectionChanged(connectionGeneration);
        AutoCompositionRecovery bootstrap = weatherBootstrap;
        if (bootstrap != null) bootstrap.reset();
    }
    static void rejectSurface(String target, String row, int width, int height, boolean credit) {
        // An unpaged credit can exceed a box that still fits ordinary lyric pages.
        boolean changed = credit ? surfaceReadiness.reject(target, row)
                : surfaceReadiness.reject(target, row, width, height);
        if (!changed) return;
        // Measurement can happen inside composition. Defer invalidation until it returns.
        main.post(() -> { refresh(); recompose(); });
    }
    /** A resized lyric box may now fit a page that the previous size could not. */
    static void surfaceMeasured(String target, int width, int height) {
        if ("weather".equals(target) && symbols.weatherSizeModifier != null) return;
        if (!surfaceReadiness.measured(target, width, height)) return;
        main.post(() -> { refresh(); recompose(); });
    }
    private static boolean surfaceReady(String target) {
        return ready() && surfaceReadiness.allows(target, stateKeys.of(state));
    }
    private static boolean ready() {
        return wantsLyrics() || artworkRelease.retainLyrics(android.os.SystemClock.elapsedRealtime());
    }
    private static Object nativeFadeModifier(Object modifier) throws Exception {
        if (symbols.graphicsLayer == null) return modifier;
        return symbols.graphicsLayer.invoke(null, AndroidAutoResolver.graphicsLayerArgs(
                symbols.graphicsLayer.getParameterCount(),
                modifier == null ? symbols.emptyModifier : modifier, nativeAlpha));
    }
    private static boolean wantsLyrics() {
        Bundle s = state;
        return sharedCoreInstalled && takeover && enabled && s != null
                && AutoPrototypePolicy.fresh(s.getLong("sampledAt"), android.os.SystemClock.elapsedRealtime())
                && AutoResponseCredit.packetAllowed(s.getBoolean("orgSource"), s.getLong("creditFetchedAtMs"), System.currentTimeMillis())
                && !AutoLyricPresentation.nativeArtwork(s.getBoolean("documentResolved"),
                        s.getBoolean("hasSyncedLyrics"), s.getLong("firstVocalStartMs", Long.MAX_VALUE),
                        s.getLong("lastVocalEndMs"), AutoPrototypePolicy.position(s.getLong("positionMs"),
                                s.getLong("sampledAt"), s.getBoolean("playing"), s.getDouble("playbackRate", 1d), android.os.SystemClock.elapsedRealtime()),
                        s.getBoolean("stress"), s.getBoolean("creditOutroVisible"));
    }
    private static boolean fullReady() {
        Bundle s = state;
        return AutoPrototypePolicy.fullPlayerTakeover(surfaceReady("player-full"), s != null && s.getBoolean("hasSyncedLyrics"),
                s != null && s.getBoolean("stress"),
                true);
    }
    private static Object findMediaModel(Object[] args) {
        if (args == null || symbols.mediaModelDump == null) return null;
        Class<?> type = symbols.mediaModelDump.getDeclaringClass();
        for (Object arg : args) if (type.isInstance(arg)) return arg;
        return null;
    }
    private static boolean isSpotifyModel(Object vm) {
        if (vm == null) return false;
        try {
            for (Method getter : symbols.mediaModelGetters) {
                Object observable = getter.invoke(vm);
                Object value = observable == null ? null : symbols.mediaObservableRead.invoke(observable);
                if (value instanceof ComponentName) return "com.spotify.music".equals(((ComponentName) value).getPackageName());
            }
        } catch (ReflectiveOperationException ignored) { }
        return false;
    }
    private static boolean isSpotifyPlaybackActive() {
        Bundle s = state;
        return s != null && AutoPrototypePolicy.fresh(s.getLong("sampledAt"), android.os.SystemClock.elapsedRealtime())
                && (s.getBoolean("playing") || s.getBoolean("stress"));
    }
    private static boolean isSpotifySelected() {
        return mediaModels.isSpotifySelected(AndroidAutoPrototype::isSpotifyModel, isSpotifyPlaybackActive());
    }
    private static boolean weatherVisible() {
        boolean fullVisible = hasVisibleFullPlayer();
        for (WeakReference<AutoLyricsView> ref : canvases) {
            AutoLyricsView view = ref.get();
            if (surfaceReady("weather") && view != null && "weather".equals(view.getTag())
                    && isViewOnActiveSurface(view, fullVisible)) return true;
        }
        return false;
    }
    private static boolean hasVisibleFullPlayer() {
        for (WeakReference<AutoLyricsView> ref : canvases) {
            AutoLyricsView view = ref.get();
            if (view != null && "player-full".equals(view.getTag())
                    && isViewOnActiveSurface(view, false)) return true;
        }
        return false;
    }
    private static boolean isViewOnActiveSurface(View view, boolean fullPlayerVisible) {
        if (view == null) return false;
        Display display = view.getDisplay();
        if (display == null) return false;
        Object tag = view.getTag();
        return AutoPrototypePolicy.surfaceVisible(
                tag == null ? "" : String.valueOf(tag),
                view.isAttachedToWindow(),
                view.isShown(),
                view.getWindowVisibility() == View.VISIBLE,
                display.getDisplayId(),
                display.getName(),
                display.getState() == Display.STATE_ON,
                fullPlayerVisible);
    }
    private static boolean visible(View view) {
        if (view == null) return false;
        boolean fullVisible = !"player-full".equals(view.getTag()) && hasVisibleFullPlayer();
        return isViewOnActiveSurface(view, fullVisible);
    }
    private static boolean creditPresented(Bundle sample) {
        if (sample == null) return false;
        for (WeakReference<AutoLyricsView> ref : canvases) {
            AutoLyricsView view = ref.get();
            if (visible(view) && view.creditVisibleFor(sample.getInt("generation"), sample.getString("trackUri", ""))) return true;
        }
        return false;
    }
    private static void refresh() {
        boolean spotify = isSpotifySelected();
        Bundle sample = state;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean fresh = sample != null && AutoPrototypePolicy.fresh(sample.getLong("sampledAt"), now);
        boolean creditAllowed = sample != null && AutoResponseCredit.packetAllowed(
                sample.getBoolean("orgSource"), sample.getLong("creditFetchedAtMs"), System.currentTimeMillis());
        long position = sample == null ? 0 : AutoPrototypePolicy.position(sample.getLong("positionMs"),
                sample.getLong("sampledAt"), sample.getBoolean("playing"), sample.getDouble("playbackRate", 1d), now);
        long lastVocalEnd = sample == null ? 0 : sample.getLong("lastVocalEndMs");
        boolean hasCredit = sample != null && AutoResponseCredit.hasCredit(
                sample.getString("creditWriters"), sample.getStringArrayList("creditLabels"));
        boolean creditWindowOpen = sample != null && AutoResponseCredit.outroWindow(
                sample.getBoolean("hasSyncedLyrics"), lastVocalEnd, position, hasCredit);
        boolean valid = AutoPrototypePolicy.sessionValid(
                enabled, spotify, sample != null && !sample.getString("trackUri", "").isEmpty(),
                fresh, creditAllowed);
        boolean connected = playbackHold.update(valid, sample != null
                && AutoPrototypePolicy.playbackActive(sample.getBoolean("playing"), sample.getBoolean("stress")),
                now, AutoDisplaySettings.pauseSeconds() * 1000L);
        takeover = connected;
        String session = sample == null ? null : sample.getInt("generation") + ":" + sample.getString("trackUri", "");
        boolean creditVisible = creditWindow.update(session, valid, sample != null && takeover && !sample.getBoolean("stress"),
                sample != null && sample.getBoolean("hasSyncedLyrics"), lastVocalEnd,
                position, hasCredit, creditPresented(sample), now);
        boolean nativeArtwork = sample != null && AutoLyricPresentation.nativeArtwork(
                sample.getBoolean("documentResolved"), sample.getBoolean("hasSyncedLyrics"),
                sample.getLong("firstVocalStartMs", Long.MAX_VALUE), sample.getLong("lastVocalEndMs"),
                position, sample.getBoolean("stress"), creditVisible);
        if (sample != null) {
            // Keep an outgoing view's sample intact while the host fades its credit away.
            sample = new Bundle(sample);
            sample.putBoolean("creditOutroVisible", creditVisible);
            if (creditVisible) sample.putLong("creditStartedAtMs", creditWindow.startedAtMs());
            state = sample;
        }
        boolean wasReleasing = artworkRelease.running();
        artworkRelease.update(session,
                wantsLyrics(), valid, com.eza.spicyex.ui.Motion.animationsEnabled() && symbols.graphicsLayer != null, now);
        nativeAlpha = artworkRelease.nativeAlpha(now);
        main.removeCallbacks(releaseFrame);
        if (artworkRelease.running()) main.postDelayed(releaseFrame, FRAME_INTERVAL_MS);
        boolean active = ready(), weather = weatherVisible(), fullActive = fullReady();
        boolean dockPromotionActive = effectiveDockPromotionActive(spotify);
        boolean cardTakeoverActive = dockPromotionActive && !dockPreemptedByHigherPriority();
        syncDockPromotion(dockPromotionActive);
        boolean playerActive = surfaceReady("player") || surfaceReady(AutoSurfaceFit.TARGET_PLAYER_META);
        if (!AutoPrototypePolicy.shouldRetainCompactOwnedMode(active, artworkRelease.running(), spotify, weather)
                || cardTakeoverActive) {
            compactOwnedMode = AutoCompactPlacement.SlotMode.NONE;
        }
        if ((!fullActive && !artworkRelease.running()) || !spotify) {
            fullOwnedSurface = AutoPrototypePolicy.FullOwnedSurface.NONE;
        }
        if (active && spotify && connectionWeatherEmissions == 0 && !weatherCardAbsent()) {
            if (weatherReadySinceMs == 0) weatherReadySinceMs = now;
        } else {
            weatherReadySinceMs = 0;
        }
        boolean weatherReadyChanged = surfaceReadiness.changed("weather", stateKeys.of(sample), active);
        int displaySettings = AutoDisplaySettings.signature(sample);
        boolean transitionChanged = weatherReadyChanged || playerActive != lastPlayerReady
                || cardTakeoverActive != lastCardTakeoverActive
                || displaySettings != lastDisplaySettings || fullActive != lastFullReady
                || active != lastReady || weather != lastWeather || spotify != lastSpotify
                || enabled != lastEnabled;
        if (transitionChanged) {
            boolean immediate = sample != null && AutoLyricPresentation.immediateEntrance(
                    sample.getBoolean("hasSyncedLyrics"), sample.getLong("firstVocalStartMs", Long.MAX_VALUE),
                    position);
            if (AutoPrototypePolicy.shouldCaptureArtworkTransition(fullInstalled, fullActive, lastFullReady,
                    spotify, immediate, com.eza.spicyex.ui.Motion.animationsEnabled(),
                    fullSurfaceObserved, weather)) {
                AutoArtworkTransition.capture();
            }
            lastReady = active; lastWeather = weather; lastSpotify = spotify; lastEnabled = enabled;
            lastFullReady = fullActive; lastPlayerReady = playerActive;
            lastCardTakeoverActive = cardTakeoverActive;
            lastDisplaySettings = displaySettings;
            recompose();
        }
        if (artworkRelease.running() || wasReleasing) recompose();
        // Run the full slot-table recovery pass only as a cold-start or missed-scope fallback,
        // after targeted recomposition has had its turn.
        AutoCompositionRecovery bootstrap = weatherBootstrap;
        if (bootstrap != null && AutoPrototypePolicy.shouldRecoverWeather(
                active, spotify, connectionWeatherEmissions, observedWeatherScope.get() != null,
                weatherReadySinceMs, now, weatherCardAbsent())) {
            long before = bootstrap.compositions;
            bootstrap.recover();
            if (bootstrap.compositions != before) XpLog.log("[SpicyAuto] weather bootstrap compositions="
                    + bootstrap.compositions + " scopeInvalidations=" + bootstrap.scopes + " errors=" + bootstrap.errors);
        }
        Bundle status = new Bundle();
        status.putString("process", android.app.Application.getProcessName());
        status.putString("hostBuild", com.eza.spicyex.BuildStamp.FULL);
        status.putBoolean("symbolCacheHit", symbolCacheHit);
        status.putBoolean("sharedCoreInstalled", sharedCoreInstalled);
        status.putBoolean("compactInstalled", compactInstalled);
        status.putBoolean("fullInstalled", fullInstalled);
        status.putString("hookInstallation", cachedHookInstallation);
        status.putBoolean("modernWeatherInstalled", modernWeatherInstalled);
        status.putBoolean("legacyWeatherInstalled", legacyWeatherInstalled);
        status.putString("resolverDiagnostics", cachedResolverDiagnostics);
        status.putLong("modernWeatherCalls", modernWeatherCalls);
        status.putLong("legacyWeatherCalls", legacyWeatherCalls);
        status.putLong("modernWeatherEmissions", modernWeatherEmissions);
        status.putLong("legacyWeatherEmissions", legacyWeatherEmissions);
        status.putLong("modernWeatherErrors", modernWeatherErrors);
        status.putLong("legacyWeatherErrors", legacyWeatherErrors);
        status.putString("lastWeatherError", lastWeatherError);
        status.putBoolean("ready", active);
        status.putBoolean("fresh", fresh);
        status.putBoolean("creditAllowed", creditAllowed);
        status.putBoolean("nativeArtwork", nativeArtwork);
        status.putLong("stateAgeMs", sample == null ? -1 : Math.max(0, now - sample.getLong("sampledAt")));
        status.putLong("positionMs", position);
        status.putLong("installCompletedAgeMs", installCompletedAtMs == 0 ? -1 : now - installCompletedAtMs);
        status.putLong("firstWeatherCallAgeMs", firstWeatherCallAtMs == 0 ? -1 : now - firstWeatherCallAtMs);
        status.putLong("weatherDispatchCalls", weatherDispatchCalls);
        status.putLong("firstWeatherDispatchAgeMs", firstWeatherDispatchAtMs == 0 ? -1 : now - firstWeatherDispatchAtMs);
        status.putLong("connectionWeatherEmissions", connectionWeatherEmissions);
        status.putLong("connectionWeatherObserved", connectionWeatherObserved);
        status.putInt("weatherOwners", weatherOwners.size());
        status.putBoolean("weatherBootstrapResolved", bootstrap != null);
        status.putLong("weatherBootstrapCompositions", bootstrap == null ? 0 : bootstrap.compositions);
        status.putLong("weatherBootstrapScopeInvalidations", bootstrap == null ? 0 : bootstrap.scopes);
        status.putLong("weatherBootstrapErrors", bootstrap == null ? 0 : bootstrap.errors);
        status.putBoolean("documentResolved", sample != null && sample.getBoolean("documentResolved"));
        status.putLong("firstVocalStartMs", sample == null ? Long.MAX_VALUE : sample.getLong("firstVocalStartMs", Long.MAX_VALUE));
        status.putLong("lastVocalEndMs", sample == null ? 0 : sample.getLong("lastVocalEndMs"));
        status.putBoolean("creditOutroVisible", creditVisible);
        status.putBoolean("creditWindowOpen", creditWindowOpen);
        status.putLong("creditRemainingMs", creditWindow.remainingMs(now));
        status.putBoolean("takeover", takeover);
        status.putBoolean("fullTakeover", fullActive);
        status.putBoolean("artworkRelease", artworkRelease.running());
        status.putFloat("nativeAlpha", nativeAlpha);
        status.putFloat("lyricAlpha", artworkRelease.lyricAlpha(now));
        status.putInt("pauseHoldSeconds", AutoDisplaySettings.pauseSeconds());
        status.putBoolean("showProgress", !AutoPrototypePolicy.suppressFullProgress(fullActive, spotify, fullContentHeightDp));
        status.putBoolean("suppressSongInfo", AutoPrototypePolicy.suppressFullSongInfo(fullActive, spotify,
                AutoDisplaySettings.extraLine(sample)));
        status.putFloat("fullContentHeightDp", fullContentHeightDp);
        status.putBoolean("hasSyncedLyrics", sample != null && sample.getBoolean("hasSyncedLyrics"));
        status.putBoolean("interlude", active && !sample.getBoolean("stress") && sample.getString("line", "").isEmpty());
        status.putBoolean("weatherResolved", symbols.weatherMapped());
        status.putBoolean("legacyWeatherResolved", symbols.legacyWeatherRenderer != null);
        status.putBoolean("weatherGeometryResolved", symbols.weatherSizeModifier != null);
        status.putLong("weatherSizeErrors", weatherSizeErrors);
        status.putString("lastWeatherSizeError", lastWeatherSizeError);
        status.putBoolean("weatherReady", surfaceReady("weather"));
        status.putBoolean("weatherFitRejected", !surfaceReadiness.allows("weather", stateKeys.of(sample)));
        long weatherSize = surfaceReadiness.measuredSize("weather");
        status.putString("weatherSize", (int) (weatherSize >> 32) + "x" + (int) weatherSize);
        status.putBoolean("mediaResolved", symbols.mediaContentSlot != null);
        status.putBoolean("navigationResolved", symbols.dashboardCardsRead != null);
        status.putLong("navigationSuppressed", navigationSuppressed);
        status.putInt("weatherCallerCount", symbols.weatherCallers.length);
        status.putInt("weatherCallersDeoptimized", weatherCallersDeoptimized);
        status.putLong("weatherCalls", weatherCalls); status.putLong("mediaCalls", mediaCalls);
        status.putLong("contentCalls", contentCalls); status.putLong("artSuppressed", artSuppressed);
        status.putBoolean("badgesResolved", explicitBadgeId != 0
                && (symbols.mediaBadgeListRead != null || symbols.explicitBadgeProducer != null));
        status.putLong("badgesSuppressed", badgesSuppressed);
        status.putLong("songInfoSuppressed", songInfoSuppressed);
        status.putLong("fullOwnedBadgeCalls", fullOwnedBadgeCalls);
        status.putLong("fullBadgeCalls", fullBadgeCalls); status.putLong("fullBadgeMatches", fullBadgeMatches);
        status.putBoolean("progressResolved", symbols.fullMediaProgress != null);
        status.putBoolean("thumbnailResolved", symbols.mediaThumbnail != null);
        status.putLong("progressSuppressed", progressSuppressed);
        status.putLong("thumbnailsSuppressed", thumbnailsSuppressed);
        status.putBoolean("spotifySelected", spotify);
        status.putInt("mediaModelCount", mediaModels.liveModelCount());
        status.putString("compactMode", compactOwnedMode.name());
        status.putString("compactCardSize", Math.round(compactCardWidthDp) + "x" + Math.round(compactCardHeightDp));
        status.putBoolean("weatherCardAbsent", weatherCardAbsent());
        status.putBoolean("themeCoolwalkResolved", symbols.coolwalkSchemeReader != null);
        status.putBoolean("themeTemplateResolved", symbols.templateSchemeReader != null);
        status.putString("themeReaderStatus", AutoThemeReader.diagnosticsSummary());
        status.putBoolean("cardBodyResolved", symbols.mediaCardBodies.length >= 3 && symbols.mediaPrimaryTarget != null);
        status.putBoolean("cardBodyInstalled", cardBodyInstalled);
        status.putLong("cardBodyCalls", cardBodyCalls);
        status.putLong("primaryTargetSuppressed", primaryTargetSuppressed);
        status.putBoolean("dockHookResolved", symbols.railWidgetPriorityBuilder != null
                && symbols.railHorizEntry != null && symbols.railVertEntry != null
                && symbols.railHeroLayoutField != null && symbols.vertRailWidgetFlagGetter != null
                && symbols.vertRailWidgetAllFlagGetter != null);
        status.putBoolean("dockHookInstalled", dockHookInstalled);
        status.putBoolean("dockPriorityGatesWired", dockPriorityGatesWired);
        status.putLong("dockPriorityGatesRewritten", dockPriorityGatesRewritten);
        status.putString("dockRailOrientation", observedRailOrientation.name());
        status.putBoolean("dockHeroLayout", observedHeroLayout);
        status.putBoolean("dockCanRenderWidget", dockCanRenderWidget());
        status.putBoolean("dockPreempted", dockPreemptedByHigherPriority());
        status.putBoolean("dockMiniPlayerPromoted", lastDockPromoted);
        status.putBoolean("cardTakeoverWanted", cardTakeover.isUserTakeoverWanted());
        status.putBoolean("cardTakeoverActive", cardTakeoverActive);
        status.putLong("cardTakeoverEnterTaps", cardTakeoverEnterTaps);
        status.putLong("cardTakeoverExitTaps", cardTakeoverExitTaps);
        LyricsInk activeInk = fullInk != null ? fullInk : (compactInk != null ? compactInk : weatherInk);
        if (activeInk != lastReportedInk) {
            lastReportedInk = activeInk;
            cachedThemeInk = String.valueOf(activeInk);
        }
        status.putString("themeInk", cachedThemeInk);
        // Pass 1: prune collected canvases and apply visibility so full-player state settles
        // before dashboard-card visibility checks run.
        for (int i = canvases.size() - 1; i >= 0; i--) {
            AutoLyricsView view = canvases.get(i).get();
            if (view == null) { canvases.remove(i); continue; }
            String viewTag = String.valueOf(view.getTag());
            boolean isCompactTag = "player".equals(viewTag) || AutoSurfaceFit.TARGET_PLAYER_META.equals(viewTag);
            boolean isCardTag = AutoSurfaceFit.TARGET_PLAYER_CARD.equals(viewTag);
            boolean wrongCompactSlot = ("player".equals(viewTag) && compactOwnedMode == AutoCompactPlacement.SlotMode.METADATA_SLOT)
                    || (AutoSurfaceFit.TARGET_PLAYER_META.equals(viewTag) && compactOwnedMode == AutoCompactPlacement.SlotMode.ARTWORK_SLOT);
            if (!surfaceReady(viewTag)
                    || ("player-full".equals(viewTag) && (!fullActive || !spotify))
                    || (isCardTag && !cardTakeoverActive)
                    || (isCompactTag && (!spotify || weatherVisible() || cardTakeoverActive || wrongCompactSlot))) {
                view.stop();
                view.setVisibility(View.GONE);
            } else {
                view.setVisibility(View.VISIBLE);
            }
        }
        // Pass 2: drive visible canvases and track the active target without invoking heavy metrics.
        boolean fullVisible = hasVisibleFullPlayer();
        int reportedSurfaces = 0;
        String reportedTarget = "none";
        String reportedSize = "";
        AutoLyricsView reportedView = null;
        float lyricAlpha = artworkRelease.lyricAlpha(now);
        boolean lyricWanted = wantsLyrics();
        for (int i = canvases.size() - 1; i >= 0; i--) {
            AutoLyricsView view = canvases.get(i).get();
            if (view == null || view.getVisibility() != View.VISIBLE) continue;
            String viewTag = String.valueOf(view.getTag());
            if (!isViewOnActiveSurface(view, !"player-full".equals(viewTag) && fullVisible)) {
                view.stop();
                continue;
            }
            applySurfaceInkAndGeometry(view);
            view.setAlpha(lyricAlpha);
            if (lyricWanted) view.update(state);
            else view.stop();
            reportedSurfaces++;
            if (reportedSurfaces == 1) {
                reportedTarget = viewTag;
                reportedSize = view.getWidth() + "x" + view.getHeight();
                reportedView = view;
            } else {
                reportedTarget = "multiple";
                reportedSize = "";
                reportedView = null;
            }
        }
        status.putString("target", reportedTarget);
        if (reportedSurfaces == 1) status.putString("size", reportedSize);
        int reportedViewId = System.identityHashCode(reportedView);
        boolean diagnosticsChanged = transitionChanged
                || !reportedTarget.equals(lastReportedTarget)
                || !reportedSize.equals(lastReportedSize)
                || reportedViewId != lastReportedViewIdentity
                || canvases.size() != lastCanvasCount
                || compactOwnedMode != lastReportedCompactMode;
        if (AutoPrototypePolicy.shouldRefreshDiagnostics(lastDiagnosticsAtMs, now, diagnosticsChanged)) {
            ArrayList<String> surfaceMetrics = new ArrayList<>(canvases.size());
            String nextRenderMetrics = null;
            for (int i = canvases.size() - 1; i >= 0; i--) {
                AutoLyricsView view = canvases.get(i).get();
                if (view == null) continue;
                String viewTag = String.valueOf(view.getTag());
                Bundle metrics = view.metrics();
                if (reportedSurfaces == 1 && view == reportedView) {
                    metrics.keySet();
                    nextRenderMetrics = metrics.toString();
                }
                metrics.putString("surface", viewTag);
                metrics.putBoolean("attached", view.isAttachedToWindow());
                metrics.putBoolean("hostVisible",
                        isViewOnActiveSurface(view, !"player-full".equals(viewTag) && fullVisible));
                Display display = view.getDisplay();
                metrics.putString("display", display == null ? "null"
                        : display.getName() + ":" + display.getDisplayId() + ":" + display.getState());
                metrics.putString("bounds", view.getWidth() + "x" + view.getHeight());
                metrics.keySet();
                surfaceMetrics.add(metrics.toString());
            }
            cachedSurfaceMetrics = surfaceMetrics.toString();
            cachedRenderMetrics = nextRenderMetrics;
            lastDiagnosticsAtMs = now;
            lastReportedTarget = reportedTarget;
            lastReportedSize = reportedSize;
            lastReportedViewIdentity = reportedViewId;
            lastCanvasCount = canvases.size();
            lastReportedCompactMode = compactOwnedMode;
        }
        if (reportedSurfaces == 1 && cachedRenderMetrics != null) {
            status.putString("renderMetrics", cachedRenderMetrics);
        }
        status.putString("surfaceMetrics", cachedSurfaceMetrics);
        hostStatus = status;
    }
}
