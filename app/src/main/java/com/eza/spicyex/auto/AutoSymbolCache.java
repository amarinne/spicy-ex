package com.eza.spicyex.auto;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import com.eza.spicyex.xposed.platform.XpLog;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * Version-keyed on-disk symbol cache for {@link AndroidAutoResolver}.
 *
 * <p>Only complete, validated discoveries are persisted. On warm starts, symbols re-hydrate via
 * exact reflection signatures without loading DexKit, eliminating the startup race against the
 * host's first dashboard composition. Any version mismatch, missing class, or signature drift
 * discards the file and falls back to fresh DexKit discovery.
 */
final class AutoSymbolCache {
    // Bump when AndroidAutoResolver matchers or persisted field semantics change.
    static final int RESOLVER_REVISION = 8;
    private static final String SCHEMA_VERSION = "1";
    private static final String FILE_NAME = "spicy-auto-symbols.properties";
    private static final long MAX_CACHE_BYTES = 256 * 1024;
    // Any query/reflection/ambiguity error in core or optional hook families blocks persistence so
    // transient failures never harden into permanent feature absence on warm restarts. Clean 0-match
    // absences record *Absent instead and remain cacheable for optional Coolwalk/badge families.
    private static final String[] BLOCKING_UNRESOLVED_KEYS = {
            "resolverUnresolved",
            "mediaUnresolved",
            "interopUnresolved",
            "fullTemplateUnresolved",
            "weatherUnresolved",
            "dashboardCardsUnresolved",
            "compositionRecoveryUnresolved",
            "weatherGeometryUnresolved",
            "playerSpaceUnresolved",
            "mediaBadgesUnresolved",
            "compactBadgeUnresolved",
            "fullBadgeUnresolved",
            "mediaCardTakeoverUnresolved",
            "railWidgetDockUnresolved"
    };

    private AutoSymbolCache() {}

    static File cacheFile(Context context) {
        if (context == null) return null;
        try {
            File dir = context.getNoBackupFilesDir();
            return dir == null ? null : new File(dir, FILE_NAME);
        } catch (Throwable error) {
            XpLog.log("[SpicyAuto] symbol cache storage unavailable: " + error.getClass().getSimpleName());
            return null;
        }
    }

    static String identity(Context context, int temperatureId, int explicitId) {
        ApplicationInfo app = context == null ? null : context.getApplicationInfo();
        String sourceDir = app == null ? "" : app.sourceDir;
        StringBuilder id = new StringBuilder("resolver=").append(RESOLVER_REVISION)
                .append("|module=").append(com.eza.spicyex.BuildConfig.MODULE_SOURCE_SHA256);
        if (context != null) {
            try {
                PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                long versionCode = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
                id.append('|').append(context.getPackageName())
                        .append('|').append(versionCode)
                        .append('|').append(info.lastUpdateTime);
            } catch (Throwable ignored) {
                id.append('|').append(context.getPackageName());
            }
        }
        appendApk(id, sourceDir);
        if (app != null && app.splitSourceDirs != null) {
            String[] splits = app.splitSourceDirs.clone();
            Arrays.sort(splits);
            for (String path : splits) appendApk(id, path);
        }
        id.append("|temp=").append(temperatureId).append("|explicit=").append(explicitId);
        return id.toString();
    }

    static String apkIdentity(String apk, int temperatureId, int explicitId) {
        StringBuilder id = new StringBuilder("resolver=").append(RESOLVER_REVISION)
                .append("|module=").append(com.eza.spicyex.BuildConfig.MODULE_SOURCE_SHA256);
        appendApk(id, apk);
        id.append("|temp=").append(temperatureId).append("|explicit=").append(explicitId);
        return id.toString();
    }

    private static void appendApk(StringBuilder id, String path) {
        if (path == null || path.isEmpty()) return;
        File file = new File(path);
        id.append('|').append(path).append(':').append(file.length()).append(':').append(file.lastModified());
    }

    static boolean isCacheable(AndroidAutoResolver.Results r) {
        if (r == null) return false;
        for (String key : BLOCKING_UNRESOLVED_KEYS) {
            if (r.diagnostics.containsKey(key)) return false;
        }
        if (r.mediaComposeEntry == null || r.mediaModelDump == null || r.mediaObservableRead == null
                || r.mediaModelGetters == null || r.mediaModelGetters.length == 0
                || r.mediaArtwork == null || r.mediaArtworkContent == null || r.mediaArtworkModifier == null
                || r.mediaContentSlot == null || r.mediaTextContainer == null
                || r.mediaTextAlignmentField == null || r.mediaTextAlignment == null
                || r.mediaPaddingConstructor == null || r.zeroMediaPadding == null
                || r.fillContentModifier == null || r.columnWeightModifier == null
                || r.mediaWrapHeightModifier == null || r.currentScope == null
                || r.invalidateScope == null || r.markScopeUsed == null
                || r.androidViewEmitter == null || r.androidViewNoOpField == null || r.androidViewNoOp == null
                || r.emptyModifierField == null || r.emptyModifier == null
                || r.fullMediaDispatcher == null || r.fullMediaContent == null || r.fullMediaContent.length == 0
                || r.fullMediaArtwork == null || r.fullMediaArtwork.length == 0) {
            return false;
        }
        int slotParams = r.mediaContentSlot.getParameterCount();
        if (slotParams != 21 && slotParams != 22 && slotParams != 24) return false;
        int containerParams = r.mediaTextContainer.getParameterCount();
        if (containerParams != 15 && containerParams != 16) return false;
        if (AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(slotParams)
                && (r.mediaHorizontalAlignmentField == null || r.mediaHorizontalAlignment == null)) {
            return false;
        }
        if (r.graphicsLayer != null) {
            int layerParams = r.graphicsLayer.getParameterCount();
            if (layerParams != 9 && layerParams != 10) return false;
        }
        // Coolwalk families (weather, dashboardCards, compositionRecovery, weatherGeometry):
        // optional when Coolwalk is confirmed absent (*Absent / omitted without *Unresolved) on
        // Cielo-only Gearhead, atomic whenever present, and never persisted with partial resolution.
        Object weatherCallers = nonEmpty(r.weatherCallers);
        if (!allOrNone(r.weatherRenderer, weatherCallers, r.weatherViewModel, r.dashboardDispatcher)) {
            return false;
        }
        boolean hasWeather = r.weatherRenderer != null;
        if (r.legacyWeatherRenderer != null && !hasWeather) return false;
        if (!allOrNone(r.dashboardLayout, r.dashboardCardsRead,
                r.navigationSuggestionCardField, r.navigationSuggestionCard)) {
            return false;
        }
        boolean hasDashboardCards = r.dashboardLayout != null;
        if (hasDashboardCards && !hasWeather) return false;
        Object compositionTables = nonEmpty(r.compositionTables);
        if (!allOrNone(r.compositionSlots, compositionTables)) return false;
        if (hasWeather && r.compositionSlots == null) return false;
        if (!allOrNone(r.weatherSizeModifier, r.weatherSizeValue, r.weatherObserverCallback, r.weatherModifierAll)) {
            return false;
        }
        // Dependent optional groups must be complete so partial cache records never disable a stage.
        if (!allOrNone(r.graphicsLayer, r.floatStateConstructor, r.floatStateRead, r.floatStateWrite)) return false;
        if (!allOrNone(r.fullMediaProgress, r.mediaThumbnail)) return false;
        if (!allOrNone(r.mediaBadgeContent, r.mediaBadgeListRead, r.mediaBadgeTextScope)) return false;
        if (!allOrNone(r.fullBadgePainter, r.fullBadgeDrawable, r.fullBadgeIcon,
                r.carIconRead, r.iconResourceId, r.iconResourcePackage)) {
            return false;
        }
        // Optional theme and weather-presence groups are independently isolated:
        // absence never blocks caching, and partial groups are never persisted.
        if (!allOrNone(r.weatherCardField, r.weatherCard, r.dashboardCardPayloadField)) return false;
        if (r.weatherCardField != null && !hasDashboardCards) return false;
        if (!allOrNone(r.coolwalkSchemeReader, r.coolwalkIsDark)) return false;
        if (!allOrNone(r.coolwalkSurface, r.coolwalkOnSurface, r.coolwalkTextPrimary, r.coolwalkTextSecondary)) return false;
        if (!allOrNone(r.templateSchemeReader, r.templateIsDark)) return false;
        if (!allOrNone(r.templateSurface, r.templateOnSurface, r.templateTextPrimary, r.templateTextSecondary)) return false;
        Object cardBodies = nonEmpty(r.mediaCardBodies);
        if (!allOrNone(cardBodies, r.mediaPrimaryTarget)) return false;
        if (r.mediaCardBodies != null && r.mediaCardBodies.length > 0 && r.mediaCardBodies.length < 3) return false;
        if (!allOrNone(r.railWidgetVmClass, r.railWidgetPriorityBuilder, r.railWidgetBuilderClass,
                r.railWidgetBuilderListField, r.railWidgetPairClass, r.railWidgetPairCtor,
                r.railWidgetPairFirst, r.railWidgetPairSecond, r.railWidgetMutableLiveDataCtor,
                r.liveDataGetValue, r.liveDataSetValue, r.liveDataBooleanAnd,
                r.railWidgetTypeEnum, r.railWidgetTypeInactive, r.railWidgetTypeMedia,
                r.railHorizEntry, r.railVertEntry, r.railHeroLayoutField,
                r.vertRailWidgetFlagGetter, r.vertRailWidgetAllFlagGetter)) {
            return false;
        }
        return true;
    }

    private static Object nonEmpty(Object[] array) {
        return (array != null && array.length > 0) ? array : null;
    }

    private static boolean allOrNone(Object... values) {
        boolean any = false;
        boolean all = true;
        for (Object value : values) {
            if (value != null) any = true;
            else all = false;
        }
        return !any || all;
    }

    static synchronized boolean save(File file, String identity, AndroidAutoResolver.Results r) {
        if (file == null || identity == null || identity.isEmpty() || !isCacheable(r)) return false;
        Properties props = new Properties();
        props.setProperty("identity", identity);
        props.setProperty("schemaVersion", SCHEMA_VERSION);

        putMethod(props, "weatherRenderer", r.weatherRenderer);
        putMethod(props, "legacyWeatherRenderer", r.legacyWeatherRenderer);
        putMethods(props, "weatherCallers", r.weatherCallers);
        putClass(props, "weatherViewModel", r.weatherViewModel);

        putMethod(props, "dashboardDispatcher", r.dashboardDispatcher);
        putMethod(props, "dashboardLayout", r.dashboardLayout);
        putMethod(props, "dashboardCardsRead", r.dashboardCardsRead);
        putField(props, "navigationSuggestionCardField", r.navigationSuggestionCardField);
        putField(props, "weatherCardField", r.weatherCardField);
        putField(props, "dashboardCardPayloadField", r.dashboardCardPayloadField);

        putMethod(props, "mediaComposeEntry", r.mediaComposeEntry);
        putMethod(props, "mediaArtwork", r.mediaArtwork);
        putMethod(props, "mediaArtworkContent", r.mediaArtworkContent);
        putMethod(props, "mediaArtworkModifier", r.mediaArtworkModifier);
        putMethod(props, "graphicsLayer", r.graphicsLayer);
        putConstructor(props, "floatStateConstructor", r.floatStateConstructor);
        putMethod(props, "floatStateRead", r.floatStateRead);
        putMethod(props, "floatStateWrite", r.floatStateWrite);
        putMethod(props, "mediaContentSlot", r.mediaContentSlot);
        putMethod(props, "mediaTextContainer", r.mediaTextContainer);
        putField(props, "mediaTextAlignmentField", r.mediaTextAlignmentField);
        putField(props, "mediaHorizontalAlignmentField", r.mediaHorizontalAlignmentField);
        putConstructor(props, "mediaPaddingConstructor", r.mediaPaddingConstructor);
        putMethod(props, "fillContentModifier", r.fillContentModifier);
        putMethod(props, "columnWeightModifier", r.columnWeightModifier);
        putMethod(props, "mediaWrapHeightModifier", r.mediaWrapHeightModifier);
        putMethod(props, "currentScope", r.currentScope);
        putMethod(props, "invalidateScope", r.invalidateScope);
        putMethod(props, "markScopeUsed", r.markScopeUsed);

        putFields(props, "compositionTables", r.compositionTables);
        putField(props, "compositionSlots", r.compositionSlots);

        putMethod(props, "androidViewEmitter", r.androidViewEmitter);
        putField(props, "androidViewNoOpField", r.androidViewNoOpField);
        putField(props, "emptyModifierField", r.emptyModifierField);

        putMethod(props, "weatherSizeModifier", r.weatherSizeModifier);
        putField(props, "weatherSizeValue", r.weatherSizeValue);
        putField(props, "weatherObserverCallback", r.weatherObserverCallback);
        putMethod(props, "weatherModifierAll", r.weatherModifierAll);

        putMethod(props, "mediaModelDump", r.mediaModelDump);
        putMethod(props, "mediaObservableRead", r.mediaObservableRead);
        putMethods(props, "mediaModelGetters", r.mediaModelGetters);

        putMethod(props, "fullMediaDispatcher", r.fullMediaDispatcher);
        putMethods(props, "fullMediaContent", r.fullMediaContent);
        putMethods(props, "fullMediaArtwork", r.fullMediaArtwork);
        putMethod(props, "fullMediaProgress", r.fullMediaProgress);
        putMethod(props, "mediaThumbnail", r.mediaThumbnail);

        putMethod(props, "mediaBadgeContent", r.mediaBadgeContent);
        putMethod(props, "mediaBadgeListRead", r.mediaBadgeListRead);
        putMethod(props, "explicitBadgeProducer", r.explicitBadgeProducer);
        putClass(props, "mediaBadgeTextScope", r.mediaBadgeTextScope);

        putMethod(props, "fullBadgePainter", r.fullBadgePainter);
        putMethod(props, "fullBadgeDrawable", r.fullBadgeDrawable);
        putMethod(props, "carIconRead", r.carIconRead);
        putMethod(props, "iconResourceId", r.iconResourceId);
        putMethod(props, "iconResourcePackage", r.iconResourcePackage);
        putField(props, "fullBadgeIcon", r.fullBadgeIcon);

        putMethod(props, "coolwalkSchemeReader", r.coolwalkSchemeReader);
        putMethod(props, "coolwalkIsDark", r.coolwalkIsDark);
        putMethod(props, "coolwalkSurface", r.coolwalkSurface);
        putMethod(props, "coolwalkOnSurface", r.coolwalkOnSurface);
        putMethod(props, "coolwalkTextPrimary", r.coolwalkTextPrimary);
        putMethod(props, "coolwalkTextSecondary", r.coolwalkTextSecondary);
        putMethod(props, "templateSchemeReader", r.templateSchemeReader);
        putMethod(props, "templateIsDark", r.templateIsDark);
        putMethod(props, "templateSurface", r.templateSurface);
        putMethod(props, "templateOnSurface", r.templateOnSurface);
        putMethod(props, "templateTextPrimary", r.templateTextPrimary);
        putMethod(props, "templateTextSecondary", r.templateTextSecondary);
        putMethod(props, "colorToArgb", r.colorToArgb);

        putMethods(props, "mediaCardBodies", r.mediaCardBodies);
        putMethod(props, "mediaPrimaryTarget", r.mediaPrimaryTarget);
        putClass(props, "railWidgetVmClass", r.railWidgetVmClass);
        putMethod(props, "railWidgetPriorityBuilder", r.railWidgetPriorityBuilder);
        putClass(props, "railWidgetBuilderClass", r.railWidgetBuilderClass);
        putField(props, "railWidgetBuilderListField", r.railWidgetBuilderListField);
        putClass(props, "railWidgetPairClass", r.railWidgetPairClass);
        putConstructor(props, "railWidgetPairCtor", r.railWidgetPairCtor);
        putField(props, "railWidgetPairFirst", r.railWidgetPairFirst);
        putField(props, "railWidgetPairSecond", r.railWidgetPairSecond);
        putConstructor(props, "railWidgetMutableLiveDataCtor", r.railWidgetMutableLiveDataCtor);
        putMethod(props, "liveDataGetValue", r.liveDataGetValue);
        putMethod(props, "liveDataSetValue", r.liveDataSetValue);
        putMethod(props, "liveDataBooleanAnd", r.liveDataBooleanAnd);
        putClass(props, "railWidgetTypeEnum", r.railWidgetTypeEnum);
        putMethod(props, "railHorizEntry", r.railHorizEntry);
        putMethod(props, "railVertEntry", r.railVertEntry);
        putField(props, "railHeroLayoutField", r.railHeroLayoutField);
        putMethod(props, "vertRailWidgetFlagGetter", r.vertRailWidgetFlagGetter);
        putMethod(props, "vertRailWidgetAllFlagGetter", r.vertRailWidgetAllFlagGetter);

        File temporary = null;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            temporary = File.createTempFile("auto-symbols-", ".tmp", parent);
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                props.store(out, null);
            }
            Files.move(temporary.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | SecurityException ignored) {
            return false;
        } finally {
            if (temporary != null && temporary.exists()) temporary.delete();
        }
    }

    static synchronized AndroidAutoResolver.Results load(File file, String identity, ClassLoader loader) {
        if (file == null || identity == null || identity.isEmpty() || loader == null
                || !file.isFile() || file.length() == 0 || file.length() > MAX_CACHE_BYTES) {
            return null;
        }
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(file)) {
            props.load(in);
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            file.delete();
            return null;
        }
        if (!identity.equals(props.getProperty("identity"))
                || !SCHEMA_VERSION.equals(props.getProperty("schemaVersion"))) {
            return null;
        }
        try {
            AndroidAutoResolver.Results r = new AndroidAutoResolver.Results();
            r.fromCache = true;

            r.weatherRenderer = readMethod(props, "weatherRenderer", loader, false);
            r.legacyWeatherRenderer = readMethod(props, "legacyWeatherRenderer", loader, false);
            r.weatherCallers = readMethods(props, "weatherCallers", loader);
            r.weatherViewModel = readClass(props, "weatherViewModel", loader, false);

            r.dashboardDispatcher = readMethod(props, "dashboardDispatcher", loader, false);
            r.dashboardLayout = readMethod(props, "dashboardLayout", loader, false);
            r.dashboardCardsRead = readMethod(props, "dashboardCardsRead", loader, false);
            r.navigationSuggestionCardField = readField(props, "navigationSuggestionCardField", loader, false);
            if (r.navigationSuggestionCardField != null) {
                if (!Modifier.isStatic(r.navigationSuggestionCardField.getModifiers())
                        || !Modifier.isFinal(r.navigationSuggestionCardField.getModifiers())) {
                    throw new IllegalStateException("Cached navigation card is not static final");
                }
                r.navigationSuggestionCard = requireNonNull(r.navigationSuggestionCardField.get(null), "navigationSuggestionCard");
            }
            try {
                Field wField = readField(props, "weatherCardField", loader, false);
                Field payloadField = readField(props, "dashboardCardPayloadField", loader, false);
                if (wField != null && payloadField != null
                        && Modifier.isStatic(wField.getModifiers())
                        && Modifier.isFinal(wField.getModifiers())) {
                    Object wCard = wField.get(null);
                    if (wCard != null) {
                        r.weatherCardField = wField;
                        r.weatherCard = wCard;
                        r.dashboardCardPayloadField = payloadField;
                    }
                }
            } catch (Throwable ignored) {
                r.weatherCardField = null;
                r.weatherCard = null;
                r.dashboardCardPayloadField = null;
            }

            r.mediaComposeEntry = readMethod(props, "mediaComposeEntry", loader, true);
            r.mediaArtwork = readMethod(props, "mediaArtwork", loader, true);
            r.mediaArtworkContent = readMethod(props, "mediaArtworkContent", loader, false);
            r.mediaArtworkModifier = readMethod(props, "mediaArtworkModifier", loader, false);
            r.graphicsLayer = readMethod(props, "graphicsLayer", loader, false);
            r.floatStateConstructor = readConstructor(props, "floatStateConstructor", loader, false);
            r.floatStateRead = readMethod(props, "floatStateRead", loader, false);
            r.floatStateWrite = readMethod(props, "floatStateWrite", loader, false);
            r.mediaContentSlot = readMethod(props, "mediaContentSlot", loader, true);
            r.mediaTextContainer = readMethod(props, "mediaTextContainer", loader, true);
            r.mediaTextAlignmentField = readField(props, "mediaTextAlignmentField", loader, true);
            r.mediaTextAlignment = readStaticValue(r.mediaTextAlignmentField, "mediaTextAlignment");
            boolean needsHorizontal = AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(
                    r.mediaContentSlot.getParameterCount());
            r.mediaHorizontalAlignmentField = readField(props, "mediaHorizontalAlignmentField", loader, needsHorizontal);
            if (r.mediaHorizontalAlignmentField != null) {
                r.mediaHorizontalAlignment = readStaticValue(r.mediaHorizontalAlignmentField, "mediaHorizontalAlignment");
            }
            r.mediaPaddingConstructor = readConstructor(props, "mediaPaddingConstructor", loader, true);
            r.zeroMediaPadding = requireNonNull(
                    r.mediaPaddingConstructor.newInstance(0f, 0f, 0f, 0f), "zeroMediaPadding");
            r.fillContentModifier = readMethod(props, "fillContentModifier", loader, true);
            r.columnWeightModifier = readMethod(props, "columnWeightModifier", loader, true);
            r.mediaWrapHeightModifier = readMethod(props, "mediaWrapHeightModifier", loader, true);
            r.currentScope = readMethod(props, "currentScope", loader, true);
            r.invalidateScope = readMethod(props, "invalidateScope", loader, true);
            r.markScopeUsed = readMethod(props, "markScopeUsed", loader, true);

            r.compositionTables = readFields(props, "compositionTables", loader);
            r.compositionSlots = readField(props, "compositionSlots", loader, false);

            r.androidViewEmitter = readMethod(props, "androidViewEmitter", loader, true);
            r.androidViewNoOpField = readField(props, "androidViewNoOpField", loader, true);
            r.androidViewNoOp = readStaticValue(r.androidViewNoOpField, "androidViewNoOp");
            r.emptyModifierField = readField(props, "emptyModifierField", loader, true);
            r.emptyModifier = readStaticValue(r.emptyModifierField, "emptyModifier");

            r.weatherSizeModifier = readMethod(props, "weatherSizeModifier", loader, false);
            r.weatherSizeValue = readField(props, "weatherSizeValue", loader, false);
            r.weatherObserverCallback = readField(props, "weatherObserverCallback", loader, false);
            r.weatherModifierAll = readMethod(props, "weatherModifierAll", loader, false);

            r.mediaModelDump = readMethod(props, "mediaModelDump", loader, true);
            r.mediaObservableRead = readMethod(props, "mediaObservableRead", loader, true);
            r.mediaModelGetters = readMethods(props, "mediaModelGetters", loader);

            r.fullMediaDispatcher = readMethod(props, "fullMediaDispatcher", loader, false);
            r.fullMediaContent = readMethods(props, "fullMediaContent", loader);
            r.fullMediaArtwork = readMethods(props, "fullMediaArtwork", loader);
            r.fullMediaProgress = readMethod(props, "fullMediaProgress", loader, false);
            r.mediaThumbnail = readMethod(props, "mediaThumbnail", loader, false);

            r.mediaBadgeContent = readMethod(props, "mediaBadgeContent", loader, false);
            r.mediaBadgeListRead = readMethod(props, "mediaBadgeListRead", loader, false);
            r.explicitBadgeProducer = readMethod(props, "explicitBadgeProducer", loader, false);
            r.mediaBadgeTextScope = readClass(props, "mediaBadgeTextScope", loader, false);

            r.fullBadgePainter = readMethod(props, "fullBadgePainter", loader, false);
            r.fullBadgeDrawable = readMethod(props, "fullBadgeDrawable", loader, false);
            r.carIconRead = readMethod(props, "carIconRead", loader, false);
            r.iconResourceId = readMethod(props, "iconResourceId", loader, false);
            r.iconResourcePackage = readMethod(props, "iconResourcePackage", loader, false);
            r.fullBadgeIcon = readField(props, "fullBadgeIcon", loader, false);

            // Optional theme groups fail independently so a drift in theme discovery never
            // invalidates working Android Auto hooks.
            try {
                Method cwReader = readMethod(props, "coolwalkSchemeReader", loader, false);
                Method cwDark = readMethod(props, "coolwalkIsDark", loader, false);
                if (cwReader != null && cwDark != null) {
                    r.coolwalkSchemeReader = cwReader;
                    r.coolwalkIsDark = cwDark;
                    Method s = readMethod(props, "coolwalkSurface", loader, false);
                    Method os = readMethod(props, "coolwalkOnSurface", loader, false);
                    Method tp = readMethod(props, "coolwalkTextPrimary", loader, false);
                    Method ts = readMethod(props, "coolwalkTextSecondary", loader, false);
                    if (s != null && os != null && tp != null && ts != null) {
                        r.coolwalkSurface = s;
                        r.coolwalkOnSurface = os;
                        r.coolwalkTextPrimary = tp;
                        r.coolwalkTextSecondary = ts;
                    }
                }
            } catch (Throwable ignored) {
                r.coolwalkSchemeReader = null; r.coolwalkIsDark = null;
                r.coolwalkSurface = null; r.coolwalkOnSurface = null;
                r.coolwalkTextPrimary = null; r.coolwalkTextSecondary = null;
            }
            try {
                Method tplReader = readMethod(props, "templateSchemeReader", loader, false);
                Method tplDark = readMethod(props, "templateIsDark", loader, false);
                if (tplReader != null && tplDark != null) {
                    r.templateSchemeReader = tplReader;
                    r.templateIsDark = tplDark;
                    Method s = readMethod(props, "templateSurface", loader, false);
                    Method os = readMethod(props, "templateOnSurface", loader, false);
                    Method tp = readMethod(props, "templateTextPrimary", loader, false);
                    Method ts = readMethod(props, "templateTextSecondary", loader, false);
                    if (s != null && os != null && tp != null && ts != null) {
                        r.templateSurface = s;
                        r.templateOnSurface = os;
                        r.templateTextPrimary = tp;
                        r.templateTextSecondary = ts;
                    }
                }
            } catch (Throwable ignored) {
                r.templateSchemeReader = null; r.templateIsDark = null;
                r.templateSurface = null; r.templateOnSurface = null;
                r.templateTextPrimary = null; r.templateTextSecondary = null;
            }
            try {
                r.colorToArgb = readMethod(props, "colorToArgb", loader, false);
            } catch (Throwable ignored) {
                r.colorToArgb = null;
            }
            try {
                Method[] bodies = readMethods(props, "mediaCardBodies", loader);
                Method pt = readMethod(props, "mediaPrimaryTarget", loader, false);
                if (bodies.length >= 3 && pt != null) {
                    r.mediaCardBodies = bodies;
                    r.mediaPrimaryTarget = pt;
                }
            } catch (Throwable ignored) {
                r.mediaCardBodies = new Method[0];
                r.mediaPrimaryTarget = null;
            }
            try {
                Class<?> vmClass = readClass(props, "railWidgetVmClass", loader, false);
                Method prio = readMethod(props, "railWidgetPriorityBuilder", loader, false);
                Class<?> builderClass = readClass(props, "railWidgetBuilderClass", loader, false);
                Field builderListField = readField(props, "railWidgetBuilderListField", loader, false);
                Class<?> pairClass = readClass(props, "railWidgetPairClass", loader, false);
                Constructor<?> pairCtor = readConstructor(props, "railWidgetPairCtor", loader, false);
                Field pairFirst = readField(props, "railWidgetPairFirst", loader, false);
                Field pairSecond = readField(props, "railWidgetPairSecond", loader, false);
                Constructor<?> mldCtor = readConstructor(props, "railWidgetMutableLiveDataCtor", loader, false);
                Method getVal = readMethod(props, "liveDataGetValue", loader, false);
                Method setVal = readMethod(props, "liveDataSetValue", loader, false);
                Method boolAnd = readMethod(props, "liveDataBooleanAnd", loader, false);
                Class<?> enumClass = readClass(props, "railWidgetTypeEnum", loader, false);
                Object inactiveEnum = AndroidAutoResolver.findInactiveEnumConstant(enumClass);
                Object mediaEnum = AndroidAutoResolver.findMediaEnumConstant(enumClass);
                Method railHoriz = readMethod(props, "railHorizEntry", loader, false);
                Method railVert = readMethod(props, "railVertEntry", loader, false);
                Field heroField = readField(props, "railHeroLayoutField", loader, false);
                Method vertFlag = readMethod(props, "vertRailWidgetFlagGetter", loader, false);
                Method vertAllFlag = readMethod(props, "vertRailWidgetAllFlagGetter", loader, false);
                if (vmClass != null && prio != null && builderClass != null && builderListField != null
                        && pairClass != null && pairCtor != null && pairFirst != null && pairSecond != null
                        && mldCtor != null && getVal != null && setVal != null && boolAnd != null
                        && enumClass != null && inactiveEnum != null && mediaEnum != null
                        && railHoriz != null && railVert != null && heroField != null
                        && vertFlag != null && vertAllFlag != null) {
                    r.railWidgetVmClass = vmClass;
                    r.railWidgetPriorityBuilder = prio;
                    r.railWidgetBuilderClass = builderClass;
                    r.railWidgetBuilderListField = builderListField;
                    r.railWidgetPairClass = pairClass;
                    r.railWidgetPairCtor = pairCtor;
                    r.railWidgetPairFirst = pairFirst;
                    r.railWidgetPairSecond = pairSecond;
                    r.railWidgetMutableLiveDataCtor = mldCtor;
                    r.liveDataGetValue = getVal;
                    r.liveDataSetValue = setVal;
                    r.liveDataBooleanAnd = boolAnd;
                    r.railWidgetTypeEnum = enumClass;
                    r.railWidgetTypeInactive = inactiveEnum;
                    r.railWidgetTypeMedia = mediaEnum;
                    r.railHorizEntry = railHoriz;
                    r.railVertEntry = railVert;
                    r.railHeroLayoutField = heroField;
                    r.vertRailWidgetFlagGetter = vertFlag;
                    r.vertRailWidgetAllFlagGetter = vertAllFlag;
                }
            } catch (Throwable ignored) {
                r.railWidgetVmClass = null;
                r.railWidgetPriorityBuilder = null;
                r.railWidgetBuilderClass = null;
                r.railWidgetBuilderListField = null;
                r.railWidgetPairClass = null;
                r.railWidgetPairCtor = null;
                r.railWidgetPairFirst = null;
                r.railWidgetPairSecond = null;
                r.railWidgetMutableLiveDataCtor = null;
                r.liveDataGetValue = null;
                r.liveDataSetValue = null;
                r.liveDataBooleanAnd = null;
                r.railWidgetTypeEnum = null;
                r.railWidgetTypeInactive = null;
                r.railWidgetTypeMedia = null;
                r.railHorizEntry = null;
                r.railVertEntry = null;
                r.railHeroLayoutField = null;
                r.vertRailWidgetFlagGetter = null;
                r.vertRailWidgetAllFlagGetter = null;
            }

            if (!isCacheable(r)) throw new IllegalStateException("Cached results failed integrity check");
            r.diagnostics.put("symbolCache", "hit");
            r.diagnostics.put("weatherCallerCount", String.valueOf(r.weatherCallers.length));
            if (r.weatherRenderer != null) {
                r.diagnostics.put("weatherRenderer", r.weatherRenderer.getDeclaringClass().getName() + "." + r.weatherRenderer.getName());
            }
            if (r.dashboardLayout != null) {
                r.diagnostics.put("dashboardLayout", r.dashboardLayout.getDeclaringClass().getName() + "." + r.dashboardLayout.getName());
            }
            r.diagnostics.put("mediaContentSlot", r.mediaContentSlot.getDeclaringClass().getName() + "." + r.mediaContentSlot.getName());
            return r;
        } catch (Throwable ignored) {
            file.delete();
            return null;
        }
    }

    private static Object readStaticValue(Field field, String role) throws Exception {
        if (!Modifier.isStatic(field.getModifiers())) {
            throw new IllegalStateException("Cached " + role + " field is not static");
        }
        return requireNonNull(field.get(null), role);
    }

    private static Object requireNonNull(Object value, String role) {
        if (value == null) throw new IllegalStateException("Cached " + role + " is null");
        return value;
    }

    static String methodSignature(Method method) {
        StringBuilder sb = new StringBuilder(method.getDeclaringClass().getName())
                .append('|').append(method.getName())
                .append('|').append(method.getReturnType().getName())
                .append('|').append(method.getModifiers());
        for (Class<?> type : method.getParameterTypes()) sb.append('|').append(type.getName());
        return sb.toString();
    }

    static String constructorSignature(Constructor<?> ctor) {
        StringBuilder sb = new StringBuilder(ctor.getDeclaringClass().getName())
                .append("|<init>|").append(ctor.getModifiers());
        for (Class<?> type : ctor.getParameterTypes()) sb.append('|').append(type.getName());
        return sb.toString();
    }

    static String fieldSignature(Field field) {
        return field.getDeclaringClass().getName()
                + '|' + field.getName()
                + '|' + field.getType().getName()
                + '|' + field.getModifiers();
    }

    private static void putMethod(Properties props, String key, Method method) {
        if (method != null) props.setProperty("m." + key, methodSignature(method));
    }

    private static void putMethods(Properties props, String key, Method[] methods) {
        if (methods == null || methods.length == 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < methods.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(methodSignature(methods[i]));
        }
        props.setProperty("ma." + key, sb.toString());
    }

    private static void putConstructor(Properties props, String key, Constructor<?> ctor) {
        if (ctor != null) props.setProperty("k." + key, constructorSignature(ctor));
    }

    private static void putField(Properties props, String key, Field field) {
        if (field != null) props.setProperty("f." + key, fieldSignature(field));
    }

    private static void putFields(Properties props, String key, Field[] fields) {
        if (fields == null || fields.length == 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(fieldSignature(fields[i]));
        }
        props.setProperty("fa." + key, sb.toString());
    }

    private static void putClass(Properties props, String key, Class<?> cls) {
        if (cls != null) props.setProperty("c." + key, cls.getName());
    }

    private static Method readMethod(Properties props, String key, ClassLoader loader, boolean required) throws Exception {
        String saved = props.getProperty("m." + key);
        if (saved == null || saved.isEmpty()) {
            if (required) throw new IllegalStateException("Missing cached method " + key);
            return null;
        }
        return resolveMethod(saved, loader);
    }

    private static Method[] readMethods(Properties props, String key, ClassLoader loader) throws Exception {
        String saved = props.getProperty("ma." + key);
        if (saved == null || saved.isEmpty()) return new Method[0];
        String[] lines = saved.split("\n", -1);
        List<Method> out = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (!line.isEmpty()) out.add(resolveMethod(line, loader));
        }
        return out.toArray(new Method[0]);
    }

    private static Method resolveMethod(String sig, ClassLoader loader) throws Exception {
        int split = sig.indexOf('|');
        if (split <= 0) throw new IllegalStateException("Malformed method signature");
        Class<?> owner = Class.forName(sig.substring(0, split), false, loader);
        for (Method method : owner.getDeclaredMethods()) {
            if (methodSignature(method).equals(sig)) {
                method.setAccessible(true);
                return method;
            }
        }
        throw new NoSuchMethodException(sig);
    }

    private static Constructor<?> readConstructor(Properties props, String key, ClassLoader loader, boolean required)
            throws Exception {
        String saved = props.getProperty("k." + key);
        if (saved == null || saved.isEmpty()) {
            if (required) throw new IllegalStateException("Missing cached constructor " + key);
            return null;
        }
        int split = saved.indexOf('|');
        if (split <= 0) throw new IllegalStateException("Malformed constructor signature");
        Class<?> owner = Class.forName(saved.substring(0, split), false, loader);
        for (Constructor<?> ctor : owner.getDeclaredConstructors()) {
            if (constructorSignature(ctor).equals(saved)) {
                ctor.setAccessible(true);
                return ctor;
            }
        }
        throw new NoSuchMethodException(saved);
    }

    private static Field readField(Properties props, String key, ClassLoader loader, boolean required) throws Exception {
        String saved = props.getProperty("f." + key);
        if (saved == null || saved.isEmpty()) {
            if (required) throw new IllegalStateException("Missing cached field " + key);
            return null;
        }
        return resolveField(saved, loader);
    }

    private static Field[] readFields(Properties props, String key, ClassLoader loader) throws Exception {
        String saved = props.getProperty("fa." + key);
        if (saved == null || saved.isEmpty()) return new Field[0];
        String[] lines = saved.split("\n", -1);
        List<Field> out = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (!line.isEmpty()) out.add(resolveField(line, loader));
        }
        return out.toArray(new Field[0]);
    }

    private static Field resolveField(String sig, ClassLoader loader) throws Exception {
        int split = sig.indexOf('|');
        if (split <= 0) throw new IllegalStateException("Malformed field signature");
        Class<?> owner = Class.forName(sig.substring(0, split), false, loader);
        for (Field field : owner.getDeclaredFields()) {
            if (fieldSignature(field).equals(sig)) {
                field.setAccessible(true);
                return field;
            }
        }
        throw new NoSuchFieldException(sig);
    }

    private static Class<?> readClass(Properties props, String key, ClassLoader loader, boolean required) throws Exception {
        String saved = props.getProperty("c." + key);
        if (saved == null || saved.isEmpty()) {
            if (required) throw new IllegalStateException("Missing cached class " + key);
            return null;
        }
        Class<?> cls = Class.forName(saved, false, loader);
        if (cls.getDeclaredMethods() == null) throw new ClassNotFoundException(saved);
        return cls;
    }
}
