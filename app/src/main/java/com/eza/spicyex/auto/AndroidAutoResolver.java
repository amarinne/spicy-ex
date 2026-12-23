package com.eza.spicyex.auto;

import com.eza.spicyex.xposed.platform.ResolvedSymbolCache;
import com.eza.spicyex.xposed.platform.XpLog;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.io.File;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.Map;

/** Experimental APK discovery. A match proves structure, not visibility or hook safety. */
public final class AndroidAutoResolver {
    private AndroidAutoResolver() {}
    // Publish all three values together. The attach thread never takes the native scan lock.
    private static volatile Entry latest;

    private static final class Entry {
        final String identity;
        final ClassLoader loader;
        final Results results;

        Entry(String identity, ClassLoader loader, Results results) {
            this.identity = identity;
            this.loader = loader;
            this.results = results;
        }
    }

    public static final class Results {
        public Method weatherRenderer, legacyWeatherRenderer;
        public Method[] weatherCallers = new Method[0];
        public Class<?> weatherViewModel;
        public Method dashboardDispatcher;
        public Method dashboardLayout, dashboardCardsRead;
        public Object navigationSuggestionCard;
        Field navigationSuggestionCardField;
        public Object weatherCard;
        Field weatherCardField;
        public Field dashboardCardPayloadField;
        public Method mediaComposeEntry;
        public Method mediaArtwork;
        public Method mediaArtworkContent, mediaArtworkModifier, graphicsLayer;
        public Constructor<?> floatStateConstructor;
        public Method floatStateRead, floatStateWrite;
        public Method mediaContentSlot;
        public Method mediaTextContainer;
        public Object mediaTextAlignment, mediaHorizontalAlignment, zeroMediaPadding;
        Field mediaTextAlignmentField, mediaHorizontalAlignmentField;
        Constructor<?> mediaPaddingConstructor;
        public Method fillContentModifier, columnWeightModifier, mediaWrapHeightModifier;
        public Method currentScope;
        public Method invalidateScope;
        public Method markScopeUsed;
        public Field[] compositionTables = new Field[0];
        public Field compositionSlots;
        public Method androidViewEmitter;
        public Method weatherSizeModifier;
        public Field weatherSizeValue, weatherObserverCallback;
        public Method weatherModifierAll;
        public Object androidViewNoOp;
        public Object emptyModifier;
        Field androidViewNoOpField, emptyModifierField;
        public boolean fromCache;
        public Method mediaModelDump;
        public Method mediaObservableRead;
        public Method[] mediaModelGetters = new Method[0];
        public Method fullMediaDispatcher;
        public Method[] fullMediaContent = new Method[0];
        public Method[] fullMediaArtwork = new Method[0];
        public Method fullMediaProgress, mediaThumbnail;
        public Method mediaBadgeContent, mediaBadgeListRead, explicitBadgeProducer;
        public Class<?> mediaBadgeTextScope;
        public Method fullBadgePainter, fullBadgeDrawable, carIconRead, iconResourceId, iconResourcePackage;
        public Field fullBadgeIcon;
        // Optional Compose theme readers (isolated: misses never invalidate working AA hooks).
        public Method coolwalkSchemeReader, coolwalkIsDark;
        public Method coolwalkSurface, coolwalkOnSurface, coolwalkTextPrimary, coolwalkTextSecondary;
        public Method templateSchemeReader, templateIsDark;
        public Method templateSurface, templateOnSurface, templateTextPrimary, templateTextSecondary;
        public Method colorToArgb;
        // Optional Cielo full-card lyric takeover & standalone dock mini-player promotion.
        public Method[] mediaCardBodies = new Method[0];
        public Method mediaPrimaryTarget;
        public Class<?> railWidgetVmClass;
        public Method railWidgetPriorityBuilder;
        public Class<?> railWidgetBuilderClass;
        public Field railWidgetBuilderListField;
        public Class<?> railWidgetPairClass;
        public Constructor<?> railWidgetPairCtor;
        public Field railWidgetPairFirst, railWidgetPairSecond;
        public Constructor<?> railWidgetMutableLiveDataCtor;
        public Method liveDataGetValue, liveDataSetValue, liveDataBooleanAnd;
        public Class<?> railWidgetTypeEnum;
        public Object railWidgetTypeInactive;
        public Object railWidgetTypeMedia;
        public Method railHorizEntry, railVertEntry;
        public Field railHeroLayoutField;
        public Method vertRailWidgetFlagGetter, vertRailWidgetAllFlagGetter;
        public final Map<String, String> diagnostics = new LinkedHashMap<>();

        public boolean weatherMapped() { return weatherRenderer != null; }
    }

    public static Results resolve(String apk, ClassLoader loader, int temperatureId, int explicitId) {
        return resolve(apk, loader, temperatureId, explicitId, null);
    }

    public static Results loadCached(File file, String identity, ClassLoader loader) {
        if (identity == null || identity.isEmpty() || loader == null) return null;
        long start = System.nanoTime();
        Entry entry = latest;
        if (entry != null && entry.loader == loader && identity.equals(entry.identity)
                && AutoSymbolCache.isCacheable(entry.results)) {
            return trace(identity, entry.results, "memory", start);
        }
        Results loaded = AutoSymbolCache.load(file, identity, loader);
        if (loaded == null) return null;
        latest = new Entry(identity, loader, loaded);
        return trace(identity, loaded, "disk", start);
    }

    private static Results trace(String identity, Results r, String source, long start) {
        String run = "host=auto generation=" + Integer.toHexString(identity.hashCode()) + " source=" + source;
        XpLog.log("[SpicyAuto] dexkit_trace " + run + " nativeAttempts=" + ("scan".equals(source) ? 1 : 0)
                + " elapsedMs=" + (System.nanoTime() - start) / 1_000_000);
        family(run, r, "weather", r.weatherRenderer);
        family(run, r, "dashboardCards", r.dashboardLayout);
        family(run, r, "media", r.mediaComposeEntry);
        family(run, r, "interop", r.androidViewEmitter);
        family(run, r, "compositionRecovery", r.compositionSlots);
        family(run, r, "weatherGeometry", r.weatherSizeModifier);
        family(run, r, "fullTemplate", r.fullMediaDispatcher);
        family(run, r, "playerSpace", r.fullMediaProgress);
        family(run, r, "compactBadge", r.mediaBadgeContent);
        family(run, r, "fullBadge", r.fullBadgePainter);
        family(run, r, "explicitBadgeProducer", r.explicitBadgeProducer);
        family(run, r, "theme", r.coolwalkSchemeReader != null ? r.coolwalkSchemeReader : r.templateSchemeReader);
        family(run, r, "mediaCardTakeover", r.mediaPrimaryTarget);
        family(run, r, "railWidgetDock", r.railWidgetPriorityBuilder);
        return r;
    }

    private static void family(String run, Results r, String name, java.lang.reflect.Member member) {
        boolean failed = r.diagnostics.containsKey("resolverUnresolved") || r.diagnostics.containsKey(name + "Unresolved");
        String status = failed ? "query_error" : member == null ? "no_match" : "resolved";
        String descriptor = member instanceof Method ? ResolvedSymbolCache.signature((Method) member)
                : member == null ? "-" : member.getDeclaringClass().getName() + "|" + member.getName();
        XpLog.log("[SpicyAuto] dexkit_family " + run + " family=" + name + " status=" + status
                + " descriptor=" + descriptor);
    }

    /**
     * The weather owner resolves first. Handing it back before the remaining families scan lets
     * the installer hook and deoptimize it while the host may still be composing its first card.
     */
    public static synchronized Results resolve(String apk, ClassLoader loader, int temperatureId, int explicitId,
                                               Consumer<Results> onWeatherReady) {
        return resolve(apk, loader, temperatureId, explicitId, null,
                AutoSymbolCache.apkIdentity(apk, temperatureId, explicitId), onWeatherReady);
    }

    public static synchronized Results resolve(String apk, ClassLoader loader, int temperatureId, int explicitId,
                                               File cacheFile, String cacheIdentity,
                                               Consumer<Results> onWeatherReady) {
        String identity = (cacheIdentity != null && !cacheIdentity.isEmpty())
                ? cacheIdentity : AutoSymbolCache.apkIdentity(apk, temperatureId, explicitId);
        long start = System.nanoTime();
        Entry entry = latest;
        Results cached = entry != null && entry.loader == loader && identity.equals(entry.identity)
                ? trace(identity, entry.results, "memory", start) : loadCached(cacheFile, identity, loader);
        if (cached != null) {
            if (onWeatherReady != null) {
                try { onWeatherReady.accept(cached); }
                catch (Throwable error) { XpLog.log("[SpicyAuto] weather install failed", error); }
            }
            return cached;
        }
        Results result = new Results();
        try {
            System.loadLibrary("dexkit");
            try (DexKitBridge dex = DexKitBridge.create(apk)) {
                dex.setThreadNum(2);
                // Resolve and hook the upstream RailWidgetVM priority builder first: it is a single
                // string-anchored lookup (<100ms) and Gearhead builds the priority table once during
                // early projection startup, before the full multi-family scan completes.
                try { railWidgetDock(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("railWidgetDockAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("railWidgetDockUnresolved", error.toString()); }
                if (onWeatherReady != null && result.railWidgetPriorityBuilder != null) {
                    try { onWeatherReady.accept(result); }
                    catch (Throwable error) { result.diagnostics.put("railWidgetDockInstallUnresolved", error.toString()); }
                }
                try { weather(dex, loader, temperatureId, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("weatherAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("weatherUnresolved", error.toString()); }
                // Install the weather hook here, before the unrelated families delay it.
                if (onWeatherReady != null) {
                    try { onWeatherReady.accept(result); }
                    catch (Throwable error) { result.diagnostics.put("weatherInstallUnresolved", error.toString()); }
                }
                try { dashboardCards(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("dashboardCardsAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("dashboardCardsUnresolved", error.toString()); }
                try { media(dex, loader, result); }
                catch (Throwable error) { result.diagnostics.put("mediaUnresolved", error.toString()); }
                try { interop(dex, loader, result); }
                catch (Throwable error) { result.diagnostics.put("interopUnresolved", error.toString()); }
                try { compositionRecovery(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("compositionRecoveryAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("compositionRecoveryUnresolved", error.toString()); }
                try { weatherGeometry(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("weatherGeometryAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("weatherGeometryUnresolved", error.toString()); }
                try { fullTemplate(dex, loader, result); }
                catch (Throwable error) { result.diagnostics.put("fullTemplateUnresolved", error.toString()); }
                try { playerSpace(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("playerSpaceAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("playerSpaceUnresolved", error.toString()); }
                try { mediaBadges(dex, loader, explicitId, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("mediaBadgesAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("mediaBadgesUnresolved", error.toString()); }
                try { theme(dex, loader, result); }
                catch (Throwable error) { result.diagnostics.put("themeUnresolved", error.toString()); }
                try { mediaCardTakeover(dex, loader, result); }
                catch (AnchorAbsentException absent) { result.diagnostics.put("mediaCardTakeoverAbsent", absent.getMessage()); }
                catch (Throwable error) { result.diagnostics.put("mediaCardTakeoverUnresolved", error.toString()); }
            }
        } catch (Throwable error) {
            result.diagnostics.put("resolverUnresolved", error.toString());
        }
        boolean saved = AutoSymbolCache.save(cacheFile, identity, result);
        if (cacheFile != null) result.diagnostics.put("symbolCache", saved ? "miss-saved" : "miss-unsaved");
        // Cache failures too. Repeated attachment must not rescan the APK or repeatedly load native code.
        latest = new Entry(identity, loader, result);
        return trace(identity, result, "scan", start);
    }

    /** Signals a clean 0-match anchor absence (distinct from transient query/reflection/ambiguity errors). */
    static final class AnchorAbsentException extends IllegalStateException {
        AnchorAbsentException(String message) { super(message); }
    }

    private static List<MethodData> find(DexKitBridge dex, MethodMatcher matcher) {
        return dex.findMethod(FindMethod.create().matcher(matcher));
    }

    private static MethodData one(String role, List<MethodData> methods) {
        if (methods.size() != 1) throw new IllegalStateException(role + ": expected one match, got " + methods.size());
        return methods.get(0);
    }

    /** Only for top-level presence anchors of optional families: 0 matches means confirmed absence, >1 is an error. */
    private static MethodData oneOrAbsent(String role, List<MethodData> methods) {
        if (methods.isEmpty()) throw new AnchorAbsentException(role + ": expected one match, got 0");
        return one(role, methods);
    }

    private static boolean invokesOwner(MethodData method, String owner) {
        for (MethodData call : method.getInvokes()) if (owner.equals(call.getClassName())) return true;
        return false;
    }

    static int mediaContentSlotComposerIndex(int paramCount) {
        if (paramCount != 21 && paramCount != 22 && paramCount != 24)
            throw new IllegalArgumentException("Unsupported mediaContentSlot arity: " + paramCount);
        return paramCount - 4;
    }

    static int mediaContentSlotComposerIndex(Method slot) {
        if (slot == null) throw new IllegalStateException("Media content slot unresolved");
        return mediaContentSlotComposerIndex(slot.getParameterCount());
    }

    static String mediaContentSlotComposerType(Method slot) {
        int index = mediaContentSlotComposerIndex(slot);
        return slot.getParameterTypes()[index].getName();
    }

    static boolean mediaContentSlotHasHorizontalAlignment(int paramCount) {
        mediaContentSlotComposerIndex(paramCount);
        return paramCount >= 22;
    }

    static int mediaTextContainerDefaultMask(Object horizontalAlignment) {
        return mediaTextContainerDefaultMask(15, horizontalAlignment);
    }

    static int mediaTextContainerDefaultMask(int paramCount, Object horizontalAlignment) {
        if (paramCount != 15 && paramCount != 16)
            throw new IllegalArgumentException("Unsupported mediaTextContainer arity: " + paramCount);
        int mask = horizontalAlignment != null ? 128 : (128 | 256);
        return paramCount == 16 ? (mask | 2048) : mask;
    }

    static Object[] mediaTextContainerArgs(int paramCount, Object textSlot, Object emptySlot,
            Object interaction, float width, Object fillModifier, Object zeroPadding,
            Object horizontalAlignment, Object textAlignment, Object composer) {
        int defaultMask = mediaTextContainerDefaultMask(paramCount, horizontalAlignment);
        if (paramCount == 15) {
            return new Object[]{textSlot, emptySlot, interaction, width, fillModifier, true,
                    zeroPadding, null, horizontalAlignment, false, textAlignment, composer,
                    0, 0, defaultMask};
        }
        if (paramCount == 16) {
            return new Object[]{textSlot, emptySlot, interaction, width, fillModifier, true,
                    zeroPadding, null, horizontalAlignment, false, textAlignment, 0f, composer,
                    0, 0, defaultMask};
        }
        throw new IllegalArgumentException("Unsupported mediaTextContainer arity: " + paramCount);
    }

    static boolean matchesMediaContentSlotSignature(List<String> types, String entryComposerType) {
        if (types == null || (types.size() != 21 && types.size() != 22 && types.size() != 24)
                || entryComposerType == null) return false;
        int composerIndex = mediaContentSlotComposerIndex(types.size());
        if (types.size() == 24 && (!"boolean".equals(types.get(18)) || !isReferenceType(types.get(19)))) {
            return false;
        }
        return types.get(0).equals(types.get(1)) && types.get(1).equals(types.get(2))
                && "long".equals(types.get(4)) && "float".equals(types.get(5))
                && "boolean".equals(types.get(6)) && "boolean".equals(types.get(7))
                && "boolean".equals(types.get(8)) && "boolean".equals(types.get(9))
                && "float".equals(types.get(13)) && "boolean".equals(types.get(14)) && "boolean".equals(types.get(15))
                && entryComposerType.equals(types.get(composerIndex))
                && "int".equals(types.get(composerIndex + 1))
                && "int".equals(types.get(composerIndex + 2))
                && "int".equals(types.get(composerIndex + 3));
    }

    static boolean matchesGraphicsLayerSignature(List<String> types, String modifierType) {
        if (types == null || modifierType == null || (types.size() != 9 && types.size() != 10)) return false;
        if (!modifierType.equals(types.get(0))) return false;
        int floatEnd = types.size() - 4;
        for (int i = 1; i < floatEnd; i++) if (!"float".equals(types.get(i))) return false;
        return types.subList(types.size() - 3, types.size()).equals(Arrays.asList("boolean", "int", "int"));
    }

    static Object[] graphicsLayerArgs(int paramCount, Object modifier, float alpha) {
        if (paramCount == 10) return new Object[]{modifier, 0f, 0f, alpha, 0f, 0f, null, false, 0, 131067};
        if (paramCount == 9) return new Object[]{modifier, 0f, 0f, alpha, 0f, null, false, 0, 131067};
        throw new IllegalArgumentException("Unsupported graphicsLayer arity: " + paramCount);
    }

    static boolean isReferenceType(String typeName) {
        if (typeName == null || typeName.isEmpty() || typeName.endsWith("[]") || typeName.startsWith("[")) {
            return false;
        }
        switch (typeName) {
            case "void":
            case "boolean":
            case "byte":
            case "short":
            case "char":
            case "int":
            case "long":
            case "float":
            case "double":
                return false;
            default:
                return true;
        }
    }

    static boolean matchesWeatherRendererSignature(int modifiers, List<String> params, String returnType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() == 4
                && isReferenceType(params.get(0)) && isReferenceType(params.get(1))
                && isReferenceType(params.get(2)) && "int".equals(params.get(3));
    }

    static boolean matchesAndroidViewCoreSignature(int modifiers, List<String> params, String returnType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() >= 6 && params.size() <= 8
                && params.get(0).equals(params.get(2))
                && "int".equals(params.get(params.size() - 1));
    }

    static boolean matchesAndroidViewEmitterSignature(int modifiers, List<String> params, String returnType,
                                                      List<String> coreParams) {
        if (!Modifier.isStatic(modifiers) || !"void".equals(returnType)
                || params == null || params.size() != 6
                || !params.get(0).equals(params.get(2))
                || !"int".equals(params.get(4)) || !"int".equals(params.get(5))) {
            return false;
        }
        if (coreParams == null) return true;
        return coreParams.size() >= 6
                && params.get(0).equals(coreParams.get(0))
                && params.get(1).equals(coreParams.get(1))
                && coreParams.contains(params.get(3));
    }

    static boolean matchesMediaArtworkSignature(int modifiers, List<String> params, String returnType,
                                                String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() == 7
                && "android.graphics.Bitmap".equals(params.get(0))
                && "float".equals(params.get(2))
                && "boolean".equals(params.get(4))
                && composerType != null && composerType.equals(params.get(5))
                && "int".equals(params.get(6));
    }

    static boolean matchesFullMediaLayoutSignature(int modifiers, List<String> params, String returnType,
                                                   String modelType, String modifierType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && modelType != null && modifierType != null && composerType != null
                && params.contains(modelType) && params.contains(modifierType) && params.contains(composerType);
    }

    static boolean matchesFullMediaContentSignature(int modifiers, List<String> params, String returnType,
                                                    String modelType, String modifierType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() == 4
                && modelType != null && modelType.equals(params.get(0))
                && modifierType != null && modifierType.equals(params.get(1))
                && composerType != null && composerType.equals(params.get(2))
                && "int".equals(params.get(3));
    }

    static boolean matchesComposeTextSignature(int modifiers, List<String> params, String returnType,
                                               String modifierType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() >= 6
                && "java.lang.String".equals(params.get(0))
                && modifierType != null && modifierType.equals(params.get(1))
                && composerType != null && params.contains(composerType);
    }

    static boolean matchesFullMediaPlaceholderSignature(int modifiers, List<String> params, String returnType,
                                                        String modifierType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && modifierType != null && composerType != null
                && params.equals(Arrays.asList(modifierType, composerType, "int"));
    }

    static boolean matchesFullMediaArtworkSignature(int modifiers, List<String> params, String returnType,
                                                    String modelType, String modifierType, String composerType) {
        if (!Modifier.isStatic(modifiers) || !"void".equals(returnType)
                || params == null || modelType == null || modifierType == null || composerType == null
                || params.size() < 3 || params.size() > 5) {
            return false;
        }
        String artModel = params.get(0);
        if (!isReferenceType(artModel) || modelType.equals(artModel) || modifierType.equals(artModel)
                || !composerType.equals(params.get(params.size() - 2))
                || !"int".equals(params.get(params.size() - 1))) {
            return false;
        }
        int cursor = 1;
        int end = params.size() - 2;
        if (cursor < end && "boolean".equals(params.get(cursor))) cursor++;
        if (cursor < end && modifierType.equals(params.get(cursor))) cursor++;
        return cursor == end;
    }

    static boolean matchesFullMediaProgressSignature(int modifiers, List<String> params, String returnType,
                                                     String progressModelType, String modifierType,
                                                     String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && progressModelType != null && modifierType != null && composerType != null
                && params.equals(Arrays.asList(progressModelType, modifierType, composerType, "int"));
    }

    static boolean matchesMediaThumbnailSignature(int modifiers, List<String> params, String returnType,
                                                  String modifierType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() == 5
                && modifierType != null && composerType != null
                && "android.graphics.Bitmap".equals(params.get(0))
                && isReferenceType(params.get(1)) && !modifierType.equals(params.get(1))
                && modifierType.equals(params.get(2))
                && composerType.equals(params.get(3))
                && "int".equals(params.get(4));
    }

    static boolean matchesFullBadgePainterSignature(int modifiers, List<String> params, String returnType,
                                                    String composerType) {
        return !Modifier.isStatic(modifiers) && !"void".equals(returnType)
                && params != null && composerType != null
                && params.equals(Arrays.asList("int", composerType, "int"));
    }

    static boolean matchesCarIconDrawableSignature(List<String> params, String returnType) {
        return "android.graphics.drawable.Drawable".equals(returnType)
                && params != null && params.size() == 3
                && "androidx.car.app.model.CarIcon".equals(params.get(1));
    }

    static boolean matchesMediaCardBodySignature(int modifiers, List<String> params, String returnType,
                                                 String slotLambdaType, String composerType) {
        if (!Modifier.isStatic(modifiers) || !"void".equals(returnType)
                || params == null || params.size() < 30
                || slotLambdaType == null || composerType == null) {
            return false;
        }
        int n = params.size();
        return slotLambdaType.equals(params.get(0))
                && slotLambdaType.equals(params.get(1))
                && slotLambdaType.equals(params.get(2))
                && isReferenceType(params.get(3))
                && "long".equals(params.get(4))
                && "float".equals(params.get(5))
                && composerType.equals(params.get(n - 5))
                && "int".equals(params.get(n - 4))
                && "int".equals(params.get(n - 3))
                && "int".equals(params.get(n - 2))
                && "int".equals(params.get(n - 1));
    }

    static boolean matchesMediaPrimaryTargetSignature(int modifiers, List<String> params, String returnType,
                                                      String interactionType, String composerType) {
        return Modifier.isStatic(modifiers) && "void".equals(returnType)
                && params != null && params.size() == 8
                && interactionType != null && interactionType.equals(params.get(2))
                && composerType != null && composerType.equals(params.get(5))
                && "int".equals(params.get(6))
                && "int".equals(params.get(7));
    }

    static Object findInactiveEnumConstant(Class<?> enumClass) {
        return findEnumConstant(enumClass, "INACTIVE");
    }

    static Object findMediaEnumConstant(Class<?> enumClass) {
        return findEnumConstant(enumClass, "MEDIA");
    }

    static Object findEnumConstant(Class<?> enumClass, String name) {
        if (enumClass == null || !enumClass.isEnum() || name == null) return null;
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) return null;
        for (Object constant : constants) {
            if (constant instanceof Enum<?> && name.equals(((Enum<?>) constant).name())) {
                return constant;
            }
        }
        return null;
    }

    static Field[] identifyPairFields(Class<?> pairClass, Constructor<?> pairCtor) throws Exception {
        List<Field> objectFields = new ArrayList<>();
        for (Field field : pairClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == Object.class) {
                field.setAccessible(true);
                objectFields.add(field);
            }
        }
        if (objectFields.size() != 2) {
            throw new IllegalStateException("Pair fields ambiguous: " + objectFields.size());
        }
        Object sentinelFirst = new Object();
        Object sentinelSecond = new Object();
        Object probe = pairCtor.newInstance(sentinelFirst, sentinelSecond);
        Field f0 = objectFields.get(0), f1 = objectFields.get(1);
        Object v0 = f0.get(probe), v1 = f1.get(probe);
        if (v0 == sentinelFirst && v1 == sentinelSecond) return new Field[]{f0, f1};
        if (v0 == sentinelSecond && v1 == sentinelFirst) return new Field[]{f1, f0};
        throw new IllegalStateException("Pair constructor did not bind expected fields");
    }

    private static boolean isUnaryFunctionInterface(DexKitBridge dex, String typeName) {
        if (!isReferenceType(typeName)) return false;
        ClassData type = dex.getClassData(typeName);
        if (type == null || !Modifier.isInterface(type.getModifiers())) return false;
        for (MethodData method : type.getMethods()) {
            if ("invoke".equals(method.getMethodName()) && method.getParamCount() == 1
                    && "java.lang.Object".equals(method.getParamTypeNames().get(0))
                    && "java.lang.Object".equals(method.getReturnTypeName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFieldOfType(ClassData owner, String typeName) {
        if (owner == null || typeName == null) return false;
        for (FieldData field : owner.getFields()) {
            if (typeName.equals(field.getTypeName())) return true;
        }
        return false;
    }

    private static int countFieldsOfType(ClassData owner, String typeName) {
        if (owner == null || typeName == null) return 0;
        int count = 0;
        for (FieldData field : owner.getFields()) {
            if (typeName.equals(field.getTypeName())) count++;
        }
        return count;
    }

    private static List<MethodData> findMediaTextContainers(MethodData slot) {
        Map<String, MethodData> containers = new LinkedHashMap<>();
        for (MethodData call : slot.getInvokes()) {
            int count = call.getParamCount();
            if (call.getClassName().equals(slot.getClassName()) && (count == 15 || count == 16)
                    && "void".equals(call.getReturnTypeName())
                    && call.getParamTypeNames().get(0).equals(slot.getParamTypeNames().get(0))
                    && call.getParamTypeNames().get(1).equals(slot.getParamTypeNames().get(1))
                    && call.getParamTypeNames().get(2).equals(slot.getParamTypeNames().get(3))
                    && (count == 15 || "float".equals(call.getParamTypeNames().get(11)))) {
                containers.put(call.getDescriptor(), call);
            }
        }
        return new ArrayList<>(containers.values());
    }

    private static boolean invokesWithOwnerType(MethodData method, HashSet<String> owners) {
        for (MethodData call : method.getInvokes()) {
            if (owners.contains(call.getClassName())) return true;
            for (String param : call.getParamTypeNames()) if (owners.contains(param)) return true;
        }
        return false;
    }

    private static Method reflective(MethodData data, ClassLoader loader) throws Exception {
        Method method = data.getMethodInstance(loader);
        method.setAccessible(true);
        return method;
    }

    private static void weather(DexKitBridge dex, ClassLoader loader, int temperatureId, Results result) throws Exception {
        if (temperatureId == 0) throw new AnchorAbsentException("Missing current_temperature resource");
        MethodData manager = oneOrAbsent("weatherManager", find(dex, MethodMatcher.create().usingStrings("GH.WeatherManager")));
        List<MethodData> constructors = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().usingNumbers(temperatureId))) {
            if (method.isConstructor() && method.getParamCount() == 0 && invokesOwner(method, manager.getClassName()))
                constructors.add(method);
        }
        MethodData model = one("weatherViewModel", constructors);
        MethodData renderer = resolveWeatherRenderer(dex, model.getClassName());
        if (!matchesWeatherRendererSignature(renderer.getModifiers(), renderer.getParamTypeNames(),
                renderer.getReturnTypeName())
                || !renderer.getUsingStrings().contains(
                        "No ViewModelStoreOwner was provided via LocalViewModelStoreOwner"))
            throw new IllegalStateException("Weather renderer structure changed");
        List<MethodData> dispatchers = new ArrayList<>();
        for (MethodData caller : renderer.getCallers()) {
            if (Modifier.isStatic(caller.getModifiers()) && caller.getParamCount() == 3
                    && "void".equals(caller.getReturnTypeName())) dispatchers.add(caller);
        }
        MethodData dispatcher = one("dashboardDispatcher", dispatchers);
        if (!consumesModel(renderer, model.getClassName()))
            throw new IllegalStateException("Weather renderer has no bounded model consumer path");
        Class<?> modelClass = Class.forName(model.getClassName(), false, loader);
        Method render = reflective(renderer, loader);
        Method dispatch = reflective(dispatcher, loader);
        result.weatherViewModel = modelClass;
        result.dashboardDispatcher = dispatch;
        result.weatherRenderer = render;
        List<Method> callers = new ArrayList<>();
        for (MethodData caller : renderer.getCallers()) {
            Method method = reflective(caller, loader);
            if (!callers.contains(method)) callers.add(method);
        }
        // Optional low-height dashboards expose a separate 6-arg weather entry for the same model.
        List<MethodData> legacy = find(dex, MethodMatcher.create()
                .usingStrings("No ViewModelStoreOwner was provided via LocalViewModelStoreOwner")
                .paramTypes(renderer.getParamTypeNames().get(0), "int", "int", model.getClassName(),
                        renderer.getParamTypeNames().get(2), "int").returnType("void"));
        if (legacy.size() == 1 && Modifier.isStatic(legacy.get(0).getModifiers())
                && consumesModel(legacy.get(0), model.getClassName(), true)) {
            MethodData entry = legacy.get(0);
            result.legacyWeatherRenderer = reflective(entry, loader);
            result.diagnostics.put("legacyWeatherRenderer", entry.getDescriptor());
            for (MethodData caller : entry.getCallers()) {
                Method method = reflective(caller, loader);
                if (!callers.contains(method)) callers.add(method);
            }
        } else result.diagnostics.put("legacyWeatherUnresolved", "No unique model-owned legacy entry");
        result.weatherCallers = callers.toArray(new Method[0]);
        result.diagnostics.put("weatherCallerCount", String.valueOf(callers.size()));
        result.diagnostics.put("weatherRenderer", renderer.getDescriptor());
        result.diagnostics.put("weatherViewModel", model.getDescriptor());
    }

    private static MethodData resolveWeatherRenderer(DexKitBridge dex, String modelClass) {
        String marker = "No ViewModelStoreOwner was provided via LocalViewModelStoreOwner";
        List<MethodData> candidates = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create()
                .usingStrings(marker).paramCount(4).returnType("void"))) {
            List<String> params = method.getParamTypeNames();
            if (matchesWeatherRendererSignature(method.getModifiers(), params, method.getReturnTypeName())
                    && isUnaryFunctionInterface(dex, params.get(1))
                    && consumesModel(method, modelClass, true)) {
                candidates.add(method);
            }
        }
        if (!candidates.isEmpty()) return one("weatherRenderer", candidates);
        return one("weatherRenderer", find(dex, MethodMatcher.create()
                .usingNumbers(-42245119, -343067436).paramCount(4).returnType("void")));
    }

    private static void dashboardCards(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.dashboardDispatcher == null) return;
        MethodData dispatcher = one("dashboardDispatcher", find(dex, MethodMatcher.create()
                .declaredClass(result.dashboardDispatcher.getDeclaringClass().getName())
                .name(result.dashboardDispatcher.getName()).paramCount(3)));
        // Gearhead 18.1 wrapped the dashboard layout body inside a CompositionLocalProvider lambda.
        List<MethodData> directLayouts = find(dex, MethodMatcher.create()
                .usingStrings("earth_minimized_card").paramCount(9).returnType("void"));
        MethodData layoutBody;
        MethodData layout;
        if (directLayouts.size() == 1 && directLayouts.get(0).getClassName().equals(dispatcher.getClassName())) {
            layoutBody = directLayouts.get(0);
            layout = layoutBody;
        } else {
            layoutBody = one("dashboardLayoutBody", find(dex, MethodMatcher.create()
                    .usingStrings("earth_minimized_card")));
            Map<String, MethodData> layouts = new LinkedHashMap<>();
            for (MethodData candidate : dispatcher.getDeclaredClass().getMethods()) {
                if (!Modifier.isStatic(candidate.getModifiers()) || candidate.getParamCount() != 9
                        || !"void".equals(candidate.getReturnTypeName())) continue;
                for (MethodData call : candidate.getInvokes()) {
                    if (call.isConstructor() && call.getClassName().equals(layoutBody.getClassName())) {
                        layouts.put(candidate.getDescriptor(), candidate);
                        break;
                    }
                }
            }
            layout = one("dashboardLayout", new ArrayList<>(layouts.values()));
        }
        if (!layout.getClassName().equals(dispatcher.getClassName())
                || !layout.getParamTypeNames().get(6).equals(dispatcher.getParamTypeNames().get(1)))
            throw new IllegalStateException("Dashboard layout owner changed");
        MethodData dump = one("navigationDump", find(dex, MethodMatcher.create()
                .usingStrings("NavigationSuggestions card", "NavigationSuggestionItem(name=", "suggestionItems = ")
                .paramTypes("java.io.PrintWriter").returnType("void")));
        HashSet<String> dumpReadOwners = new HashSet<>();
        for (UsingFieldData use : dump.getUsingFields()) {
            if (use.getUsingType().isRead() && !dump.getClassName().equals(use.getField().getClassName()))
                dumpReadOwners.add(use.getField().getClassName());
        }
        boolean semanticRenderer = false;
        for (MethodData call : dispatcher.getInvokes()) {
            if (!Modifier.isStatic(call.getModifiers()) || call.getParamCount() != 4
                    || !"void".equals(call.getReturnTypeName())
                    || !call.getUsingStrings().contains("No ViewModelStoreOwner was provided via LocalViewModelStoreOwner")
                    || !invokesOwner(call, dump.getClassName())) continue;
            if (dumpReadOwners.contains(call.getClassName()) || invokesWithOwnerType(call, dumpReadOwners)) {
                semanticRenderer = true;
                break;
            }
        }
        if (!semanticRenderer) throw new IllegalStateException("Navigation renderer is not a dashboard card");
        List<FieldData> candidates = new ArrayList<>();
        List<FieldData> weatherCandidates = new ArrayList<>();
        for (UsingFieldData use : dispatcher.getUsingFields()) {
            FieldData field = use.getField();
            if (!use.getUsingType().isRead() || !field.getClassName().equals(field.getTypeName())
                    || distinctReaders(field) != 2) continue;
            for (MethodData reader : field.getReaders()) {
                if (!"invoke".equals(reader.getMethodName()) || reader.getParamCount() != 3
                        || !"java.lang.Object".equals(reader.getReturnTypeName())) continue;
                // The suggestion producer also reads the weather singleton. Other dashboard
                // singletons do not share this producer; weather has an extra layout reader.
                for (UsingFieldData shared : reader.getUsingFields()) {
                    FieldData other = shared.getField();
                    if (!shared.getUsingType().isRead() || other.equals(field)
                            || !other.getClassName().equals(other.getTypeName())) continue;
                    for (MethodData otherReader : other.getReaders())
                        if (otherReader.getDescriptor().equals(dispatcher.getDescriptor())) {
                            if (!candidates.contains(field)) candidates.add(field);
                            if (!weatherCandidates.contains(other)) weatherCandidates.add(other);
                        }
                }
            }
        }
        if (candidates.size() != 1) throw new IllegalStateException("Navigation singleton ambiguous: " + candidates.size());
        Map<String, MethodData> listReads = new LinkedHashMap<>();
        collectDashboardCardsReads(layoutBody, listReads);
        if (listReads.isEmpty()) {
            // Gearhead 18.3 reads the card list inside a derivedStateOf lambda built by layoutBody.
            for (MethodData call : layoutBody.getInvokes()) {
                if (!call.isConstructor()) continue;
                ClassData owner = call.getDeclaredClass();
                if (owner == null) continue;
                for (MethodData method : owner.getMethods()) {
                    if ("invoke".equals(method.getMethodName())) {
                        collectDashboardCardsReads(method, listReads);
                    }
                }
            }
        }
        MethodData read = one("dashboardCardsRead", new ArrayList<>(listReads.values()));
        Field singleton = candidates.get(0).getFieldInstance(loader);
        if (!Modifier.isStatic(singleton.getModifiers()) || !Modifier.isFinal(singleton.getModifiers()))
            throw new IllegalStateException("Navigation card is not a constant singleton");
        singleton.setAccessible(true);
        Object card = singleton.get(null);
        boolean cardPayload = false;
        Field payloadField = null;
        for (Field field : result.dashboardDispatcher.getParameterTypes()[0].getDeclaredFields())
            if (!Modifier.isStatic(field.getModifiers()) && card != null && field.getType().isInstance(card)) {
                cardPayload = true;
                payloadField = field;
            }
        if (!cardPayload) throw new IllegalStateException("Navigation singleton is not a dispatcher payload");
        result.dashboardLayout = reflective(layout, loader);
        result.dashboardCardsRead = reflective(read, loader);
        result.navigationSuggestionCardField = singleton;
        result.navigationSuggestionCard = card;
        if (!weatherCandidates.isEmpty() && payloadField != null) {
            List<Field> matchedWeatherFields = new ArrayList<>();
            List<Object> matchedWeatherCards = new ArrayList<>();
            List<FieldData> matchedWeatherData = new ArrayList<>();
            for (FieldData candidate : weatherCandidates) {
                try {
                    Field wField = candidate.getFieldInstance(loader);
                    if (!Modifier.isStatic(wField.getModifiers()) || !Modifier.isFinal(wField.getModifiers())) continue;
                    wField.setAccessible(true);
                    Object wCard = wField.get(null);
                    if (wCard != null && payloadField.getType().isInstance(wCard)) {
                        matchedWeatherFields.add(wField);
                        matchedWeatherCards.add(wCard);
                        matchedWeatherData.add(candidate);
                    }
                } catch (Throwable ignored) { }
            }
            if (matchedWeatherFields.size() == 1) {
                payloadField.setAccessible(true);
                result.weatherCardField = matchedWeatherFields.get(0);
                result.weatherCard = matchedWeatherCards.get(0);
                result.dashboardCardPayloadField = payloadField;
                result.diagnostics.put("weatherCard", matchedWeatherData.get(0).getDescriptor());
            }
        }
        result.diagnostics.put("dashboardLayout", layout.getDescriptor());
        result.diagnostics.put("dashboardCardsRead", read.getDescriptor());
        result.diagnostics.put("navigationSuggestionCard", candidates.get(0).getDescriptor());
    }

    private static void collectDashboardCardsReads(MethodData source, Map<String, MethodData> out) {
        for (MethodData call : source.getInvokes()) {
            if (!Modifier.isStatic(call.getModifiers()) || call.getParamCount() != 1
                    || !"java.util.List".equals(call.getReturnTypeName()) || call.getInvokes().size() != 1) continue;
            MethodData getter = call.getInvokes().get(0);
            if (getter.getParamCount() == 0 && "java.lang.Object".equals(getter.getReturnTypeName())) {
                out.put(call.getDescriptor(), call);
            }
        }
    }

    private static int distinctReaders(FieldData field) {
        HashSet<String> descriptors = new HashSet<>();
        for (MethodData reader : field.getReaders()) descriptors.add(reader.getDescriptor());
        return descriptors.size();
    }

    private static boolean consumesModel(MethodData renderer, String model) {
        return consumesModel(renderer, model, false);
    }

    private static boolean consumesModel(MethodData renderer, String model, boolean requireTypedHolder) {
        ArrayDeque<MethodData> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        queue.add(renderer);
        depths.add(0);
        HashSet<String> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            MethodData current = queue.remove();
            int depth = depths.remove();
            if (!visited.add(current.getDescriptor())) continue;
            if (visited.size() > 128) return false;
            boolean typedHolder = !requireTypedHolder
                    || current.getParamTypeNames().contains(model)
                    || hasFieldOfType(current.getDeclaredClass(), model);
            if (typedHolder) {
                for (UsingFieldData use : current.getUsingFields())
                    if (use.getUsingType().isRead() && model.equals(use.getField().getClassName())) return true;
            }
            if (depth >= 6) continue;
            for (MethodData call : current.getInvokes()) {
                if (call.isConstructor()) {
                    ClassData owner = call.getDeclaredClass();
                    if (owner == null) continue;
                    for (MethodData method : owner.getMethods()) {
                        if ("invoke".equals(method.getMethodName())) {
                            queue.add(method);
                            depths.add(depth + 1);
                        }
                    }
                } else if (call.getParamTypeNames().contains(model)) {
                    queue.add(call);
                    depths.add(depth + 1);
                }
            }
        }
        return false;
    }

    private static void media(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        MethodData compose = one("mediaCompose", find(dex, MethodMatcher.create().usingStrings("GH.ComposeMediaPlayer")));
        MethodData dump = one("mediaModelDump", find(dex, MethodMatcher.create().usingStrings("\n         mediaApp: ")));
        List<MethodData> entries = new ArrayList<>();
        for (MethodData method : compose.getDeclaredClass().getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && "void".equals(method.getReturnTypeName())
                    && method.getParamCount() >= 14 && method.getParamCount() <= 18
                    && method.getParamTypeNames().contains(dump.getClassName())) entries.add(method);
        }
        MethodData entry = one("mediaComposeEntry", entries);
        if (!invokesOwner(entry, dump.getClassName())) throw new IllegalStateException("Media entry has no model calls");
        String entryComposerType = entry.getParamTypeNames().get(entry.getParamCount() - 4);
        MethodData artwork = resolveMediaArtwork(dex, compose, entryComposerType);
        if (!artwork.getClassName().equals(compose.getClassName())
                || !matchesMediaArtworkSignature(artwork.getModifiers(), artwork.getParamTypeNames(),
                        artwork.getReturnTypeName(), entryComposerType))
            throw new IllegalStateException("Media artwork shape changed");
        Method parent = reflective(entry, loader);
        Method art = reflective(artwork, loader);
        Method modelDump = reflective(dump, loader);
        Map<String, MethodData> readers = new LinkedHashMap<>();
        Map<String, MethodData> getters = new LinkedHashMap<>();
        for (MethodData call : dump.getInvokes()) {
            if (call.getParamCount() == 0 && !Modifier.isStatic(call.getModifiers())) {
                if ("java.lang.Object".equals(call.getReturnTypeName())) readers.put(call.getDescriptor(), call);
                else if (dump.getClassName().equals(call.getClassName()) && !"void".equals(call.getReturnTypeName()))
                    getters.put(call.getDescriptor(), call);
            }
        }
        MethodData readerData = one("mediaObservableRead", new ArrayList<>(readers.values()));
        Method reader = reflective(readerData, loader);
        List<Method> modelGetters = new ArrayList<>();
        for (MethodData getter : getters.values()) {
            if (getter.getReturnTypeName().equals(readerData.getClassName())) modelGetters.add(reflective(getter, loader));
        }
        if (modelGetters.isEmpty()) throw new IllegalStateException("Media model has no observable getters");
        result.mediaModelDump = modelDump;
        result.mediaObservableRead = reader;
        result.mediaModelGetters = modelGetters.toArray(new Method[0]);
        List<MethodData> slots = new ArrayList<>();
        for (MethodData candidate : entry.getDeclaredClass().getMethods()) {
            if (!Modifier.isStatic(candidate.getModifiers()) || !"void".equals(candidate.getReturnTypeName())
                    || !matchesMediaContentSlotSignature(candidate.getParamTypeNames(), entryComposerType)) continue;
            if (!findMediaTextContainers(candidate).isEmpty()) slots.add(candidate);
        }
        MethodData slot = one("mediaContentSlot", slots);
        int slotComposerIndex = mediaContentSlotComposerIndex(slot.getParamCount());
        String composerType = slot.getParamTypeNames().get(slotComposerIndex);
        MethodData container = one("mediaTextContainer", findMediaTextContainers(slot));
        String modifierType = slot.getParamTypeNames().get(12);
        HashSet<String> modifierOwners = new HashSet<>();
        for (MethodData call : container.getInvokes()) {
            if (call.getParamCount() == 1 && call.getReturnTypeName().equals(modifierType)
                    && call.getParamTypeNames().get(0).equals(modifierType)) modifierOwners.add(call.getClassName());
        }
        List<MethodData> fills = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create().usingNumbers(3, 1.0f))) {
            if (modifierOwners.contains(candidate.getClassName()) && candidate.getReturnTypeName().equals(modifierType)
                    && candidate.getParamTypeNames().equals(Arrays.asList(modifierType, "float"))) fills.add(candidate);
        }
        MethodData fill = one("fillContentModifier", fills);
        Map<String, FieldData> alignments = new LinkedHashMap<>();
        for (UsingFieldData use : slot.getUsingFields())
            if (use.getUsingType().isRead() && use.getField().getTypeName().equals(slot.getParamTypeNames().get(16)))
                alignments.put(use.getField().getDescriptor(), use.getField());
        if (alignments.size() != 1) throw new IllegalStateException("Media alignment ambiguous");
        Field alignment = alignments.values().iterator().next().getFieldInstance(loader);
        alignment.setAccessible(true);
        Object textAlignment = alignment.get(null);
        Field horizontalField = null;
        Object horizontalAlignment = null;
        if (mediaContentSlotHasHorizontalAlignment(slot.getParamCount())) {
            String horizontalType = slot.getParamTypeNames().get(17);
            if (!horizontalType.equals(container.getParamTypeNames().get(8)))
                throw new IllegalStateException("Media horizontal alignment slot mismatch");
            Map<String, FieldData> horizontalFields = new LinkedHashMap<>();
            for (UsingFieldData use : slot.getUsingFields()) {
                if (use.getUsingType().isRead() && use.getField().getTypeName().equals(horizontalType))
                    horizontalFields.put(use.getField().getDescriptor(), use.getField());
            }
            if (horizontalFields.size() != 1) throw new IllegalStateException("Media horizontal alignment ambiguous");
            horizontalField = horizontalFields.values().iterator().next().getFieldInstance(loader);
            horizontalField.setAccessible(true);
            horizontalAlignment = horizontalField.get(null);
            if (horizontalAlignment == null) throw new IllegalStateException("Media horizontal alignment null");
        }
        List<MethodData> paddingConstructors = new ArrayList<>();
        for (MethodData call : container.getInvokes())
            if (call.isConstructor() && call.getParamTypeNames().equals(Arrays.asList("float", "float", "float", "float")))
                paddingConstructors.add(call);
        Constructor<?> padding = one("mediaPadding", paddingConstructors).getConstructorInstance(loader);
        padding.setAccessible(true);
        result.mediaTextAlignmentField = alignment;
        result.mediaTextAlignment = textAlignment;
        result.mediaHorizontalAlignmentField = horizontalField;
        result.mediaHorizontalAlignment = horizontalAlignment;
        result.mediaPaddingConstructor = padding;
        result.zeroMediaPadding = padding.newInstance(0f, 0f, 0f, 0f);
        result.mediaTextContainer = reflective(container, loader);
        result.fillContentModifier = reflective(fill, loader);
        List<MethodData> weights = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create().usingStrings("invalid weight; must be greater than zero")
                .paramTypes(modifierType, "float", "boolean").returnType(modifierType)))
            if (Modifier.isStatic(candidate.getModifiers())) weights.add(candidate);
        result.columnWeightModifier = reflective(one("columnWeightModifier", weights), loader);
        List<MethodData> wraps = new ArrayList<>();
        for (MethodData call : container.getInvokes())
            if (Modifier.isStatic(call.getModifiers()) && call.getReturnTypeName().equals(modifierType)
                    && call.getParamTypeNames().equals(Arrays.asList(modifierType, slot.getParamTypeNames().get(16), "boolean")))
                wraps.add(call);
        result.mediaWrapHeightModifier = reflective(one("mediaWrapHeightModifier", wraps), loader);
        result.diagnostics.put("mediaTextContainer", container.getDescriptor());
        result.diagnostics.put("fillContentModifier", fill.getDescriptor());
        List<MethodData> scopeEnds = new ArrayList<>();
        for (MethodData call : slot.getInvokes()) {
            if (call.getClassName().equals(composerType) && call.getParamCount() == 0
                    && !call.getReturnTypeName().equals("void") && !call.getReturnTypeName().equals("boolean")) scopeEnds.add(call);
        }
        MethodData scopeEnd = one("scopeEnd", scopeEnds);
        List<MethodData> scopeReaders = new ArrayList<>(), invalidators = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create().paramCount(0).returnType(scopeEnd.getReturnTypeName()))) {
            for (MethodData call : candidate.getInvokes()) if (call.getClassName().equals("java.util.ArrayList")
                    && call.getMethodName().equals("get")) { scopeReaders.add(candidate); break; }
        }
        for (MethodData candidate : find(dex, MethodMatcher.create().declaredClass(scopeEnd.getReturnTypeName())
                .paramCount(0).returnType("void"))) {
            for (MethodData call : candidate.getInvokes()) if (call.getParamCount() == 2
                    && call.getParamTypeNames().get(0).equals(scopeEnd.getReturnTypeName())
                    && call.getParamTypeNames().get(1).equals("java.lang.Object")
                    && call.getReturnTypeName().equals("int")) { invalidators.add(candidate); break; }
        }
        result.currentScope = reflective(one("currentScope", scopeReaders), loader);
        result.invalidateScope = reflective(one("invalidateScope", invalidators), loader);
        List<MethodData> markers = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create().declaredClass(scopeEnd.getReturnTypeName())
                .paramCount(0).returnType("void").usingNumbers(1))) {
            if (candidate.getInvokes().isEmpty()) markers.add(candidate);
        }
        result.markScopeUsed = reflective(one("markScopeUsed", markers), loader);


        result.mediaContentSlot = reflective(slot, loader);
        result.diagnostics.put("mediaContentSlot", slot.getDescriptor());
        result.mediaArtwork = art;
        result.mediaComposeEntry = parent;
        result.diagnostics.put("mediaComposeEntry", entry.getDescriptor());
        result.diagnostics.put("mediaArtwork", artwork.getDescriptor());
        // The background lambda owns the whole card artwork, including its tint layer.
        MethodData background = one("mediaArtworkContent", findMediaArtworkContentLambdas(artwork));
        List<MethodData> modifiers = new ArrayList<>();
        for (MethodData call : background.getInvokes()) {
            if (call.getReturnTypeName().equals(modifierType)
                    && call.getParamTypeNames().equals(Arrays.asList(composerType, modifierType))) modifiers.add(call);
        }
        List<MethodData> layers = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().returnType(modifierType)
                .usingNumbers(1024, 65536))) {
            if (matchesGraphicsLayerSignature(method.getParamTypeNames(), modifierType)) layers.add(method);
        }
        result.mediaArtworkContent = reflective(background, loader);
        result.mediaArtworkModifier = reflective(one("mediaArtworkModifier", modifiers), loader);
        result.graphicsLayer = reflective(one("graphicsLayer", layers), loader);
        MethodData floatState = one("floatState", find(dex, MethodMatcher.create().usingStrings("MutableFloatState(value=")));
        Class<?> stateType = Class.forName(floatState.getClassName(), false, loader);
        result.floatStateConstructor = stateType.getDeclaredConstructor(float.class);
        result.floatStateConstructor.setAccessible(true);
        List<MethodData> reads = new ArrayList<>(), writes = new ArrayList<>();
        for (MethodData method : floatState.getDeclaredClass().getMethods()) {
            if (method.getParamCount() == 0 && method.getReturnTypeName().equals("float")) reads.add(method);
            if (!"<init>".equals(method.getMethodName()) && method.getParamTypeNames().equals(Arrays.asList("float"))
                    && method.getReturnTypeName().equals("void")) writes.add(method);
        }
        result.floatStateRead = reflective(one("floatStateRead", reads), loader);
        result.floatStateWrite = reflective(one("floatStateWrite", writes), loader);
        result.diagnostics.put("mediaArtworkContent", background.getDescriptor());
    }

    private static MethodData resolveMediaArtwork(DexKitBridge dex, MethodData compose, String composerType) {
        List<MethodData> tagged = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create()
                .declaredClass(compose.getClassName()).usingStrings("albumArt").paramCount(7).returnType("void"))) {
            if (matchesMediaArtworkSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), composerType)) {
                tagged.add(method);
            }
        }
        if (!tagged.isEmpty()) return one("mediaArtwork", tagged);
        ClassData composeClass = compose.getDeclaredClass();
        if (composeClass != null) {
            List<MethodData> structural = new ArrayList<>();
            for (MethodData method : composeClass.getMethods()) {
                if (matchesMediaArtworkSignature(method.getModifiers(), method.getParamTypeNames(),
                        method.getReturnTypeName(), composerType)
                        && !findMediaArtworkContentLambdas(method).isEmpty()) {
                    structural.add(method);
                }
            }
            if (!structural.isEmpty()) return one("mediaArtwork", structural);
        }
        return one("mediaArtwork", find(dex, MethodMatcher.create()
                .usingStrings("albumArt").usingNumbers(1865263564)));
    }

    private static List<MethodData> findMediaArtworkContentLambdas(MethodData artwork) {
        Map<String, MethodData> backgrounds = new LinkedHashMap<>();
        for (MethodData constructor : artwork.getInvokes()) {
            if (!constructor.isConstructor()) continue;
            ClassData owner = constructor.getDeclaredClass();
            if (owner == null) continue;
            for (MethodData method : owner.getMethods()) {
                if (!"invoke".equals(method.getMethodName()) || method.getParamCount() != 3) continue;
                for (MethodData call : method.getInvokes()) {
                    if (call.getParamCount() == 5 && "android.graphics.Bitmap".equals(call.getParamTypeNames().get(0))
                            && call.getClassName().equals(artwork.getClassName())) {
                        backgrounds.put(method.getDescriptor(), method);
                        break;
                    }
                }
            }
        }
        return new ArrayList<>(backgrounds.values());
    }

    private static void compositionRecovery(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.currentScope == null) throw new IllegalStateException("Composer unresolved");
        MethodData reader = oneOrAbsent("compositionSlotReader", find(dex, MethodMatcher.create()
                .usingStrings("Cannot read while a writer is pending").paramCount(0)));
        Class<?> tableType = Class.forName(reader.getClassName(), false, loader);
        if (!Iterable.class.isAssignableFrom(tableType)) throw new IllegalStateException("Slot table structure changed");
        List<Field> arrays = new ArrayList<>(), tables = new ArrayList<>();
        for (Field field : tableType.getDeclaredFields())
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == Object[].class) arrays.add(field);
        if (arrays.size() != 1) throw new IllegalStateException("Composition slots ambiguous");
        for (Field field : result.currentScope.getDeclaringClass().getDeclaredFields())
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == tableType) tables.add(field);
        if (tables.isEmpty() || tables.size() > 2) throw new IllegalStateException("Composer tables ambiguous");
        for (Field field : tables) field.setAccessible(true);
        Field slots = arrays.get(0); slots.setAccessible(true);
        result.compositionTables = tables.toArray(new Field[0]);
        result.compositionSlots = slots;
        result.diagnostics.put("compositionSlotReader", reader.getDescriptor());
    }

    private static void interop(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        MethodData emitter = resolveAndroidViewEmitter(dex);
        boolean core = false;
        for (MethodData call : emitter.getInvokes()) {
            if (call.getClassName().equals(emitter.getClassName())
                    && matchesAndroidViewCoreSignature(call.getModifiers(), call.getParamTypeNames(),
                            call.getReturnTypeName())
                    && call.getUsingStrings().contains("Invalid applier")) {
                core = true;
                break;
            }
        }
        if (!core) throw new IllegalStateException("AndroidView core edge changed");
        Method reflected = reflective(emitter, loader);
        Class<?> factory = reflected.getParameterTypes()[0], modifier = reflected.getParameterTypes()[1];
        for (Field field : reflected.getDeclaringClass().getDeclaredFields()) if (Modifier.isStatic(field.getModifiers()) && factory.equals(field.getType())) {
            field.setAccessible(true); result.androidViewNoOpField = field; result.androidViewNoOp = field.get(null);
        }
        for (Field field : modifier.getDeclaredFields()) if (Modifier.isStatic(field.getModifiers()) && modifier.isAssignableFrom(field.getType())) {
            field.setAccessible(true); result.emptyModifierField = field; result.emptyModifier = field.get(null);
        }
        if (result.androidViewNoOp == null || result.emptyModifier == null) throw new IllegalStateException("Interop defaults unresolved");
        result.androidViewEmitter = reflected;
        result.diagnostics.put("androidViewEmitter", emitter.getDescriptor());
    }

    private static MethodData resolveAndroidViewEmitter(DexKitBridge dex) {
        Map<String, MethodData> candidates = new LinkedHashMap<>();
        for (MethodData core : find(dex, MethodMatcher.create().usingStrings("Invalid applier").returnType("void"))) {
            if (!matchesAndroidViewCoreSignature(core.getModifiers(), core.getParamTypeNames(),
                    core.getReturnTypeName())) {
                continue;
            }
            for (MethodData caller : core.getCallers()) {
                if (caller.getClassName().equals(core.getClassName())
                        && matchesAndroidViewEmitterSignature(caller.getModifiers(), caller.getParamTypeNames(),
                                caller.getReturnTypeName(), core.getParamTypeNames())) {
                    candidates.put(caller.getDescriptor(), caller);
                }
            }
        }
        if (!candidates.isEmpty()) return one("androidViewEmitter", new ArrayList<>(candidates.values()));
        List<MethodData> legacy = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().usingNumbers(-1783766393))) {
            if (matchesAndroidViewEmitterSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), null)) {
                legacy.add(method);
            }
        }
        return one("androidViewEmitter", legacy);
    }

    private static void weatherGeometry(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.androidViewEmitter == null) return;
        String function = result.androidViewEmitter.getParameterTypes()[0].getName();
        String modifier = result.androidViewEmitter.getParameterTypes()[1].getName();
        // Compose's size observer starts with IntSize(Int.MIN_VALUE, Int.MIN_VALUE).
        List<MethodData> nodes = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().paramTypes(function)
                .usingNumbers(-9223372034707292160L))) if (method.isConstructor()) nodes.add(method);
        MethodData node = oneOrAbsent("sizeObserverNode", nodes);
        MethodData measure = one("sizeObserverMeasure", find(dex, MethodMatcher.create()
                .declaredClass(node.getClassName()).paramTypes("long").returnType("void")));
        List<MethodData> boxes = new ArrayList<>(), creators = new ArrayList<>();
        for (MethodData call : measure.getInvokes())
            if (call.isConstructor() && call.getParamTypeNames().equals(Arrays.asList("long"))) boxes.add(call);
        if (!invokesOwner(measure, function)) throw new IllegalStateException("Size observer callback changed");
        for (MethodData caller : node.getCallers()) if (caller.getParamCount() == 0) creators.add(caller);
        String element = one("sizeObserverElement", creators).getClassName();
        List<MethodData> modifiers = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().paramTypes(modifier, function).returnType(modifier)))
            if (Modifier.isStatic(method.getModifiers()) && invokesOwner(method, element)) modifiers.add(method);
        List<Field> fields = new ArrayList<>();
        for (Field field : Class.forName(one("sizeObserverValue", boxes).getClassName(), false, loader).getDeclaredFields())
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == long.class) fields.add(field);
        if (fields.size() != 1) throw new IllegalStateException("Size observer value changed");
        List<Field> callbacks = new ArrayList<>();
        for (Field field : Class.forName(element, false, loader).getDeclaredFields())
            if (!Modifier.isStatic(field.getModifiers()) && field.getType().getName().equals(function)) callbacks.add(field);
        if (callbacks.size() != 1) throw new IllegalStateException("Size observer element callback changed");
        List<Method> predicates = new ArrayList<>();
        for (Method method : result.androidViewEmitter.getParameterTypes()[1].getMethods())
            if (!Modifier.isStatic(method.getModifiers()) && method.getReturnType() == boolean.class
                    && method.getParameterCount() == 1 && method.getParameterTypes()[0].getName().equals(function)) predicates.add(method);
        if (predicates.size() != 1) throw new IllegalStateException("Modifier element traversal changed");
        callbacks.get(0).setAccessible(true);
        predicates.get(0).setAccessible(true);
        fields.get(0).setAccessible(true);
        result.weatherSizeValue = fields.get(0);
        result.weatherObserverCallback = callbacks.get(0);
        result.weatherModifierAll = predicates.get(0);
        MethodData factory = one("sizeObserverModifier", modifiers);
        result.weatherSizeModifier = reflective(factory, loader);
        result.diagnostics.put("weatherSizeModifier", factory.getDescriptor());
        result.diagnostics.put("weatherObserverCallback", callbacks.get(0).toString());
        result.diagnostics.put("weatherModifierAll", predicates.get(0).toString());
    }

    private static void fullTemplate(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        MethodData dispatcher = one("fullMediaDispatcher", find(dex, MethodMatcher.create().usingStrings(
                "contentWidth=%s, contentHeight=%s. Using media playback layout with media width=%s and media height=%s")));
        if (dispatcher.getParamCount() != 6 || !dispatcher.getParamTypeNames().get(0).equals("float")
                || !dispatcher.getParamTypeNames().get(1).equals("float"))
            throw new IllegalStateException("Full dispatcher shape changed");
        String model = dispatcher.getParamTypeNames().get(2);
        String modifier = dispatcher.getParamTypeNames().get(3);
        String composer = dispatcher.getParamTypeNames().get(4);
        one("fullModel", find(dex, MethodMatcher.create().declaredClass(model).usingStrings("MediaPlaybackUiModel(header=")));
        Map<String, ClassData> ownerClasses = new LinkedHashMap<>();
        for (MethodData call : dispatcher.getInvokes()) {
            if (!matchesFullMediaLayoutSignature(call.getModifiers(), call.getParamTypeNames(),
                    call.getReturnTypeName(), model, modifier, composer)) continue;
            ClassData owner = call.getDeclaredClass();
            if (owner != null) ownerClasses.put(owner.getName(), owner);
        }
        HashSet<String> placeholders = new HashSet<>();
        ClassData dispatcherClass = dispatcher.getDeclaredClass();
        if (dispatcherClass != null) {
            for (MethodData candidate : dispatcherClass.getMethods()) {
                if (matchesFullMediaPlaceholderSignature(candidate.getModifiers(), candidate.getParamTypeNames(),
                        candidate.getReturnTypeName(), modifier, composer)) {
                    placeholders.add(candidate.getDescriptor());
                }
            }
        }
        List<MethodData> contentMethods = resolveFullMediaContent(dex, ownerClasses, model, modifier, composer);
        List<MethodData> artworkMethods = resolveFullMediaArtwork(dex, ownerClasses, placeholders, model, modifier, composer);
        List<Method> content = new ArrayList<>(), artwork = new ArrayList<>();
        for (MethodData method : contentMethods) content.add(reflective(method, loader));
        for (MethodData method : artworkMethods) artwork.add(reflective(method, loader));
        result.fullMediaDispatcher = reflective(dispatcher, loader);
        result.fullMediaContent = content.toArray(new Method[0]);
        result.fullMediaArtwork = artwork.toArray(new Method[0]);
        result.diagnostics.put("fullMediaDispatcher", dispatcher.getDescriptor());
    }

    private static List<MethodData> resolveFullMediaContent(DexKitBridge dex, Map<String, ClassData> ownerClasses,
                                                            String model, String modifier, String composer) {
        Map<String, MethodData> structural = new LinkedHashMap<>();
        for (ClassData owner : ownerClasses.values()) {
            for (MethodData method : owner.getMethods()) {
                if (!matchesFullMediaContentSignature(method.getModifiers(), method.getParamTypeNames(),
                        method.getReturnTypeName(), model, modifier, composer)) continue;
                for (MethodData call : method.getInvokes()) {
                    if (matchesComposeTextSignature(call.getModifiers(), call.getParamTypeNames(),
                            call.getReturnTypeName(), modifier, composer)) {
                        structural.put(method.getDescriptor(), method);
                        break;
                    }
                }
            }
        }
        if (!structural.isEmpty()) {
            List<MethodData> sorted = new ArrayList<>(structural.values());
            sorted.sort(Comparator.comparing(MethodData::getDescriptor));
            return sorted;
        }
        List<MethodData> legacy = new ArrayList<>();
        for (int key : new int[]{-860189913, 460604537}) {
            MethodData method = one("fullContent" + key, find(dex, MethodMatcher.create().usingNumbers(key)));
            if (!matchesFullMediaContentSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), model, modifier, composer))
                throw new IllegalStateException("Full metadata shape changed");
            ClassData owner = method.getDeclaredClass();
            if (owner != null) ownerClasses.put(owner.getName(), owner);
            legacy.add(method);
        }
        return legacy;
    }

    private static List<MethodData> resolveFullMediaArtwork(DexKitBridge dex, Map<String, ClassData> ownerClasses,
                                                            HashSet<String> placeholders, String model,
                                                            String modifier, String composer) {
        Map<String, MethodData> structural = new LinkedHashMap<>();
        if (!placeholders.isEmpty()) {
            for (ClassData owner : ownerClasses.values()) {
                for (MethodData method : owner.getMethods()) {
                    if (!matchesFullMediaArtworkSignature(method.getModifiers(), method.getParamTypeNames(),
                            method.getReturnTypeName(), model, modifier, composer)) continue;
                    for (MethodData call : method.getInvokes()) {
                        if (placeholders.contains(call.getDescriptor())) {
                            structural.put(method.getDescriptor(), method);
                            break;
                        }
                    }
                }
            }
        }
        if (!structural.isEmpty()) {
            HashSet<String> artworkModels = new HashSet<>();
            for (MethodData method : structural.values()) artworkModels.add(method.getParamTypeNames().get(0));
            if (artworkModels.size() != 1) throw new IllegalStateException("Full artwork model ambiguous");
            List<MethodData> sorted = new ArrayList<>(structural.values());
            sorted.sort(Comparator.comparing(MethodData::getDescriptor));
            return sorted;
        }
        List<MethodData> legacy = new ArrayList<>();
        for (int key : new int[]{8693722, 172151532, 371671564}) {
            MethodData method = one("fullArtwork" + key, find(dex, MethodMatcher.create().usingNumbers(key)));
            if (!ownerClasses.containsKey(method.getClassName())
                    || !matchesFullMediaArtworkSignature(method.getModifiers(), method.getParamTypeNames(),
                            method.getReturnTypeName(), model, modifier, composer))
                throw new IllegalStateException("Full artwork shape changed");
            legacy.add(method);
        }
        return legacy;
    }

    private static void playerSpace(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.fullMediaDispatcher == null || result.mediaContentSlot == null) return;
        MethodData progressModel = one("progressModel", find(dex, MethodMatcher.create()
                .usingStrings("PlaybackProgressUiModel(timeFlow=")));
        String fullModifier = result.fullMediaDispatcher.getParameterTypes()[3].getName();
        String fullComposer = result.fullMediaDispatcher.getParameterTypes()[4].getName();
        MethodData progress = resolveFullMediaProgress(dex, progressModel.getClassName(), fullModifier, fullComposer);
        if (!matchesFullMediaProgressSignature(progress.getModifiers(), progress.getParamTypeNames(),
                progress.getReturnTypeName(), progressModel.getClassName(), fullModifier, fullComposer))
            throw new IllegalStateException("Full progress shape changed");
        result.fullMediaProgress = reflective(progress, loader);
        result.diagnostics.put("fullMediaProgress", progress.getDescriptor());
        String slotClass = result.mediaContentSlot.getDeclaringClass().getName();
        String slotModifier = result.mediaContentSlot.getParameterTypes()[12].getName();
        String slotComposer = mediaContentSlotComposerType(result.mediaContentSlot);
        MethodData thumbnail = resolveMediaThumbnail(dex, slotClass, slotModifier, slotComposer);
        if (!thumbnail.getClassName().equals(slotClass)
                || !matchesMediaThumbnailSignature(thumbnail.getModifiers(), thumbnail.getParamTypeNames(),
                        thumbnail.getReturnTypeName(), slotModifier, slotComposer))
            throw new IllegalStateException("Compact thumbnail shape changed");
        result.mediaThumbnail = reflective(thumbnail, loader);
        result.diagnostics.put("mediaThumbnail", thumbnail.getDescriptor());
    }

    private static MethodData resolveFullMediaProgress(DexKitBridge dex, String progressModelType,
                                                       String modifierType, String composerType) {
        List<MethodData> tagged = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create().usingStrings("slider")
                .paramTypes(progressModelType, modifierType, composerType, "int").returnType("void"))) {
            if (matchesFullMediaProgressSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), progressModelType, modifierType, composerType)) {
                tagged.add(method);
            }
        }
        if (!tagged.isEmpty()) return one("fullMediaProgress", tagged);
        List<MethodData> typed = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create()
                .paramTypes(progressModelType, modifierType, composerType, "int").returnType("void"))) {
            if (matchesFullMediaProgressSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), progressModelType, modifierType, composerType)) {
                typed.add(method);
            }
        }
        if (!typed.isEmpty()) return one("fullMediaProgress", typed);
        return one("fullMediaProgress", find(dex, MethodMatcher.create()
                .usingStrings("slider").usingNumbers(1804370868).paramCount(4).returnType("void")));
    }

    private static MethodData resolveMediaThumbnail(DexKitBridge dex, String slotClass,
                                                    String modifierType, String composerType) {
        List<MethodData> structural = new ArrayList<>();
        for (MethodData method : find(dex, MethodMatcher.create()
                .declaredClass(slotClass).paramCount(5).returnType("void"))) {
            if (matchesMediaThumbnailSignature(method.getModifiers(), method.getParamTypeNames(),
                    method.getReturnTypeName(), modifierType, composerType)) {
                structural.add(method);
            }
        }
        if (!structural.isEmpty()) return one("mediaThumbnail", structural);
        return one("mediaThumbnail", find(dex, MethodMatcher.create()
                .usingNumbers(1454845343).paramCount(5).returnType("void")));
    }

    private static void mediaBadges(DexKitBridge dex, ClassLoader loader, int explicitId, Results result) throws Exception {
        if (explicitId == 0) throw new AnchorAbsentException("Explicit drawable resource missing");
        try {
            MethodData producer = oneOrAbsent("explicitMetadataProducer", find(dex, MethodMatcher.create()
                    .usingStrings("android.media.IS_EXPLICIT").usingNumbers(explicitId)));
            result.explicitBadgeProducer = reflective(producer, loader);
            result.diagnostics.put("explicitBadgeProducer", producer.getDescriptor());
        } catch (AnchorAbsentException absent) {
            result.diagnostics.put("explicitBadgeProducerAbsent", absent.getMessage());
        } catch (Throwable error) {
            result.diagnostics.put("explicitBadgeProducerUnresolved", error.toString());
        }
        // Compact and full badge paths are independent. A template change in one must
        // not prevent the other from installing.
        try { compactBadge(dex, loader, result); }
        catch (AnchorAbsentException absent) { result.diagnostics.put("compactBadgeAbsent", absent.getMessage()); }
        catch (Throwable error) { result.diagnostics.put("compactBadgeUnresolved", error.toString()); }
        try { fullBadge(dex, loader, result); }
        catch (AnchorAbsentException absent) { result.diagnostics.put("fullBadgeAbsent", absent.getMessage()); }
        catch (Throwable error) { result.diagnostics.put("fullBadgeUnresolved", error.toString()); }
    }

    private static void compactBadge(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.mediaContentSlot == null || result.mediaTextContainer == null)
            throw new IllegalStateException("Media content slot unresolved");
        String composer = mediaContentSlotComposerType(result.mediaContentSlot);
        MethodData content = resolveCompactBadgeContent(dex, result.mediaTextContainer, composer);
        if (!content.getParamTypeNames().equals(Arrays.asList("java.lang.Object", "java.lang.Object", "java.lang.Object"))
                || !"java.lang.Object".equals(content.getReturnTypeName()))
            throw new IllegalStateException("Media badge callback shape changed");
        Map<String, MethodData> readers = new LinkedHashMap<>(), text = new LinkedHashMap<>();
        for (MethodData call : content.getInvokes()) {
            if (call.getParamCount() == 1 && "java.util.List".equals(call.getReturnTypeName()))
                readers.put(call.getDescriptor(), call);
            if (call.getParamCount() == 6 && call.getParamTypeNames().get(0).equals("java.lang.String")
                    && call.getParamTypeNames().get(3).equals(composer) && "void".equals(call.getReturnTypeName()))
                text.put(call.getDescriptor(), call);
        }
        Method callback = reflective(content, loader);
        Method reader = reflective(one("mediaBadgeListRead", new ArrayList<>(readers.values())), loader);
        Class<?> textScope = reflective(one("mediaBadgeText", new ArrayList<>(text.values())), loader).getDeclaringClass();
        result.mediaBadgeContent = callback;
        result.mediaBadgeListRead = reader;
        result.mediaBadgeTextScope = textScope;
        result.diagnostics.put("mediaBadgeContent", content.getDescriptor());
    }

    private static MethodData resolveCompactBadgeContent(DexKitBridge dex, Method mediaTextContainer, String composer) {
        Class<?>[] paramClasses = mediaTextContainer.getParameterTypes();
        String[] paramNames = new String[paramClasses.length];
        for (int i = 0; i < paramClasses.length; i++) paramNames[i] = paramClasses[i].getName();
        MethodData container = one("mediaTextContainerData", find(dex, MethodMatcher.create()
                .declaredClass(mediaTextContainer.getDeclaringClass().getName())
                .name(mediaTextContainer.getName())
                .paramTypes(paramNames)
                .returnType("void")));
        Map<String, MethodData> candidates = new LinkedHashMap<>();
        for (MethodData call : container.getInvokes()) {
            if (!call.isConstructor()) continue;
            for (MethodData scopeMethod : call.getDeclaredClass().getMethods()) {
                if (scopeMethod.getParamCount() != 6 || !"void".equals(scopeMethod.getReturnTypeName())
                        || !"java.lang.String".equals(scopeMethod.getParamTypeNames().get(0))
                        || !composer.equals(scopeMethod.getParamTypeNames().get(3))) continue;
                for (MethodData caller : scopeMethod.getCallers()) {
                    if (!caller.getParamTypeNames().equals(Arrays.asList("java.lang.Object", "java.lang.Object", "java.lang.Object"))
                            || !"java.lang.Object".equals(caller.getReturnTypeName())) continue;
                    for (MethodData invoked : caller.getInvokes()) {
                        if (invoked.getParamCount() == 1 && "java.util.List".equals(invoked.getReturnTypeName())) {
                            candidates.put(caller.getDescriptor(), caller);
                            break;
                        }
                    }
                }
            }
        }
        if (!candidates.isEmpty()) return one("mediaBadgeContent", new ArrayList<>(candidates.values()));
        return oneOrAbsent("mediaBadgeContent", find(dex, MethodMatcher.create().usingNumbers(-1612190263, 168862689)));
    }

    private static void fullBadge(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        String composer = mediaContentSlotComposerType(result.mediaContentSlot);
        MethodData painter = resolveFullBadgePainter(dex, composer);
        if (!matchesFullBadgePainterSignature(painter.getModifiers(), painter.getParamTypeNames(),
                painter.getReturnTypeName(), composer))
            throw new IllegalStateException("Car icon painter shape changed");
        List<FieldData> icons = new ArrayList<>();
        for (FieldData field : painter.getDeclaredClass().getFields())
            if (field.getTypeName().equals("androidx.car.app.model.CarIcon")) icons.add(field);
        if (icons.size() != 1) throw new IllegalStateException("Car icon field ambiguous");
        Field icon = icons.get(0).getFieldInstance(loader); icon.setAccessible(true);
        Method getIcon = icon.getType().getMethod("getIcon");
        Method resourceId = reflective(one("iconResourceId", find(dex, MethodMatcher.create()
                .declaredClass(getIcon.getReturnType().getName()).usingStrings("called getResId() on "))), loader);
        Method resourcePackage = reflective(one("iconResourcePackage", find(dex, MethodMatcher.create()
                .declaredClass(getIcon.getReturnType().getName()).usingStrings("called getResPackage() on "))), loader);
        Method drawable = reflective(one("fullBadgeDrawable", findCarIconDrawableInvokes(painter)), loader);
        result.fullBadgePainter = reflective(painter, loader);
        result.fullBadgeDrawable = drawable;
        result.fullBadgeIcon = icon; result.carIconRead = getIcon;
        result.iconResourceId = resourceId; result.iconResourcePackage = resourcePackage;
        result.diagnostics.put("fullBadgePainter", painter.getDescriptor());
    }

    private static MethodData resolveFullBadgePainter(DexKitBridge dex, String composer) {
        Map<String, MethodData> anchored = new LinkedHashMap<>();
        for (MethodData anchor : find(dex, MethodMatcher.create()
                .usingStrings("No painter was provided when rendering an inline car icon."))) {
            for (MethodData call : anchor.getInvokes()) {
                if (isFullBadgePainter(call, composer)) anchored.put(call.getDescriptor(), call);
            }
        }
        if (!anchored.isEmpty()) return one("fullBadgePainter", new ArrayList<>(anchored.values()));
        Map<String, MethodData> structural = new LinkedHashMap<>();
        for (MethodData drawable : find(dex, MethodMatcher.create()
                .returnType("android.graphics.drawable.Drawable").paramCount(3))) {
            if (!matchesCarIconDrawableSignature(drawable.getParamTypeNames(), drawable.getReturnTypeName())) continue;
            for (MethodData caller : drawable.getCallers()) {
                if (isFullBadgePainter(caller, composer)) structural.put(caller.getDescriptor(), caller);
            }
        }
        if (!structural.isEmpty()) return one("fullBadgePainter", new ArrayList<>(structural.values()));
        return oneOrAbsent("fullBadgePainter", find(dex, MethodMatcher.create().usingNumbers(-1585463547)));
    }

    private static boolean isFullBadgePainter(MethodData method, String composer) {
        if (!matchesFullBadgePainterSignature(method.getModifiers(), method.getParamTypeNames(),
                method.getReturnTypeName(), composer)) {
            return false;
        }
        ClassData owner = method.getDeclaredClass();
        return owner != null
                && countFieldsOfType(owner, "androidx.car.app.model.CarIcon") == 1
                && findCarIconDrawableInvokes(method).size() == 1;
    }

    private static List<MethodData> findCarIconDrawableInvokes(MethodData method) {
        Map<String, MethodData> drawables = new LinkedHashMap<>();
        for (MethodData call : method.getInvokes()) {
            if (matchesCarIconDrawableSignature(call.getParamTypeNames(), call.getReturnTypeName())) {
                drawables.put(call.getDescriptor(), call);
            }
        }
        return new ArrayList<>(drawables.values());
    }

    private static void theme(DexKitBridge dex, ClassLoader loader, Results result) {
        if (result.mediaContentSlot == null) return;
        String composerType = mediaContentSlotComposerType(result.mediaContentSlot);
        String colorClass = null;
        try {
            MethodData cwToString = one("coolwalkColorScheme", find(dex, MethodMatcher.create()
                    .usingStrings("CoolwalkColorScheme(primary=").name("toString").paramCount(0)));
            String cwClass = cwToString.getClassName();
            MethodData cwIsDark = one("coolwalkIsDark", findInstanceBooleanGetters(cwToString.getDeclaredClass()));
            List<MethodData> cwReaders = new ArrayList<>();
            for (MethodData candidate : find(dex, MethodMatcher.create()
                    .paramTypes(composerType).returnType(cwClass))) {
                if (Modifier.isStatic(candidate.getModifiers())
                        && invokesCompositionLocalConsume(candidate, composerType)) {
                    cwReaders.add(candidate);
                }
            }
            MethodData cwReader = one("coolwalkSchemeReader", cwReaders);
            result.coolwalkSchemeReader = reflective(cwReader, loader);
            result.coolwalkIsDark = reflective(cwIsDark, loader);
            result.diagnostics.put("coolwalkSchemeReader", cwReader.getDescriptor());
            List<MethodData> getters = longGettersInvokedBy(cwToString, cwClass);
            if (getters.size() > 30) {
                result.coolwalkSurface = reflective(getters.get(14), loader);
                result.coolwalkOnSurface = reflective(getters.get(17), loader);
                result.coolwalkTextPrimary = reflective(getters.get(29), loader);
                result.coolwalkTextSecondary = reflective(getters.get(30), loader);
            }
            colorClass = findComposeColorClass(cwToString);
        } catch (Throwable error) {
            result.diagnostics.put("coolwalkThemeUnresolved", error.toString());
        }
        try {
            MethodData tplToString = one("templateColorScheme", find(dex, MethodMatcher.create()
                    .usingStrings("TemplateColorScheme(primary=").name("toString").paramCount(0)));
            String tplClass = tplToString.getClassName();
            MethodData tplIsDark = one("templateIsDark", findInstanceBooleanGetters(tplToString.getDeclaredClass()));
            List<MethodData> tplReaders = new ArrayList<>();
            for (MethodData candidate : find(dex, MethodMatcher.create()
                    .paramTypes(composerType).returnType(tplClass))) {
                if (Modifier.isStatic(candidate.getModifiers())
                        && invokesCompositionLocalConsume(candidate, composerType)) {
                    tplReaders.add(candidate);
                }
            }
            MethodData tplReader = one("templateSchemeReader", tplReaders);
            result.templateSchemeReader = reflective(tplReader, loader);
            result.templateIsDark = reflective(tplIsDark, loader);
            result.diagnostics.put("templateSchemeReader", tplReader.getDescriptor());
            List<MethodData> getters = longGettersInvokedBy(tplToString, tplClass);
            if (getters.size() > 30) {
                result.templateSurface = reflective(getters.get(14), loader);
                result.templateOnSurface = reflective(getters.get(17), loader);
                result.templateTextPrimary = reflective(getters.get(29), loader);
                result.templateTextSecondary = reflective(getters.get(30), loader);
            }
            if (colorClass == null) colorClass = findComposeColorClass(tplToString);
        } catch (Throwable error) {
            result.diagnostics.put("templateThemeUnresolved", error.toString());
        }
        if (colorClass != null) {
            try {
                List<MethodData> converters = new ArrayList<>();
                for (MethodData candidate : find(dex, MethodMatcher.create()
                        .paramTypes("long").returnType("int"))) {
                    if (Modifier.isStatic(candidate.getModifiers()) && invokesOwner(candidate, colorClass)) {
                        converters.add(candidate);
                    }
                }
                MethodData converter = one("colorToArgb", converters);
                result.colorToArgb = reflective(converter, loader);
                result.diagnostics.put("colorToArgb", converter.getDescriptor());
            } catch (Throwable error) {
                result.diagnostics.put("colorToArgbUnresolved", error.toString());
            }
        }
    }

    private static List<MethodData> findInstanceBooleanGetters(ClassData owner) {
        List<MethodData> out = new ArrayList<>();
        if (owner == null) return out;
        for (MethodData method : owner.getMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) && method.getParamCount() == 0
                    && "boolean".equals(method.getReturnTypeName())) {
                out.add(method);
            }
        }
        return out;
    }

    private static boolean invokesCompositionLocalConsume(MethodData method, String composerType) {
        for (MethodData call : method.getInvokes()) {
            if (composerType.equals(call.getClassName()) && call.getParamCount() == 1
                    && "java.lang.Object".equals(call.getReturnTypeName())) {
                return true;
            }
        }
        return false;
    }

    private static List<MethodData> longGettersInvokedBy(MethodData toStringMethod, String ownerClass) {
        List<MethodData> out = new ArrayList<>();
        for (MethodData call : toStringMethod.getInvokes()) {
            if (ownerClass.equals(call.getClassName()) && !Modifier.isStatic(call.getModifiers())
                    && call.getParamCount() == 0 && "long".equals(call.getReturnTypeName())) {
                out.add(call);
            }
        }
        return out;
    }

    private static String findComposeColorClass(MethodData toStringMethod) {
        for (MethodData call : toStringMethod.getInvokes()) {
            if (Modifier.isStatic(call.getModifiers()) && call.getParamCount() == 1
                    && "long".equals(call.getParamTypeNames().get(0))
                    && "java.lang.String".equals(call.getReturnTypeName())) {
                return call.getClassName();
            }
        }
        return null;
    }

    private static void mediaCardTakeover(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        if (result.mediaContentSlot == null) return;
        Class<?>[] slotParamClasses = result.mediaContentSlot.getParameterTypes();
        String[] slotParamNames = new String[slotParamClasses.length];
        for (int i = 0; i < slotParamClasses.length; i++) slotParamNames[i] = slotParamClasses[i].getName();
        String slotOwner = result.mediaContentSlot.getDeclaringClass().getName();
        String slotLambdaType = slotParamNames[0];
        String composerType = mediaContentSlotComposerType(result.mediaContentSlot);
        MethodData slot = oneOrAbsent("mediaContentSlotData", find(dex, MethodMatcher.create()
                .declaredClass(slotOwner)
                .name(result.mediaContentSlot.getName())
                .paramTypes(slotParamNames)
                .returnType("void")));
        Map<String, MethodData> bodiesMap = new LinkedHashMap<>();
        for (MethodData caller : slot.getCallers()) {
            if (!slotOwner.equals(caller.getClassName())) continue;
            if (matchesMediaCardBodySignature(caller.getModifiers(), caller.getParamTypeNames(),
                    caller.getReturnTypeName(), slotLambdaType, composerType)) {
                bodiesMap.put(caller.getDescriptor(), caller);
            }
        }
        if (bodiesMap.size() < 3) {
            throw new AnchorAbsentException("mediaCardBodies: expected >=3, got " + bodiesMap.size());
        }
        List<MethodData> sortedBodies = new ArrayList<>(bodiesMap.values());
        sortedBodies.sort(Comparator.comparing(MethodData::getDescriptor));
        HashSet<String> interactionTypes = new HashSet<>();
        for (MethodData body : sortedBodies) interactionTypes.add(body.getParamTypeNames().get(3));
        if (interactionTypes.size() != 1) {
            throw new IllegalStateException("mediaCardBodyInteractionType ambiguous: " + interactionTypes);
        }
        String interactionType = interactionTypes.iterator().next();
        List<MethodData> ptCandidates = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create()
                .declaredClass(slotOwner).usingStrings("primary_target").paramCount(8).returnType("void"))) {
            if (matchesMediaPrimaryTargetSignature(candidate.getModifiers(), candidate.getParamTypeNames(),
                    candidate.getReturnTypeName(), interactionType, composerType)) {
                ptCandidates.add(candidate);
            }
        }
        MethodData primaryTarget = one("mediaPrimaryTarget", ptCandidates);
        List<Method> bodies = new ArrayList<>(sortedBodies.size());
        for (MethodData body : sortedBodies) bodies.add(reflective(body, loader));
        result.mediaCardBodies = bodies.toArray(new Method[0]);
        result.mediaPrimaryTarget = reflective(primaryTarget, loader);
        result.diagnostics.put("mediaCardBodies", String.valueOf(bodies.size()));
        result.diagnostics.put("mediaPrimaryTarget", primaryTarget.getDescriptor());
    }

    private static void railWidgetDock(DexKitBridge dex, ClassLoader loader, Results result) throws Exception {
        List<MethodData> enumClinits = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create()
                .usingStrings("INACTIVE", "IN_CALL", "MEDIA", "NAVIGATION").name("<clinit>"))) {
            ClassData owner = candidate.getDeclaredClass();
            if (owner != null && owner.getSuperClass() != null
                    && "java.lang.Enum".equals(owner.getSuperClass().getName())) {
                enumClinits.add(candidate);
            }
        }
        MethodData enumClinit = oneOrAbsent("railWidgetTypeEnum", enumClinits);
        String enumType = enumClinit.getClassName();

        List<MethodData> vmCtors = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create()
                .usingStrings("key_settings_show_rail_widget").paramCount(1))) {
            ClassData owner = candidate.getDeclaredClass();
            if (candidate.isConstructor() && owner != null && owner.getFields().size() >= 10) {
                vmCtors.add(candidate);
            }
        }
        MethodData vmCtor = one("railWidgetVmCtor", vmCtors);
        String vmOwner = vmCtor.getClassName();
        String liveDataType = vmCtor.getParamTypeNames().get(0);

        Map<String, MethodData> prioCandidates = new LinkedHashMap<>();
        for (MethodData inv : vmCtor.getInvokes()) {
            if (!inv.isConstructor()) continue;
            ClassData lambdaClass = inv.getDeclaredClass();
            if (lambdaClass == null || countInstanceFieldsOfType(lambdaClass, "java.lang.Object") != 2) continue;
            for (MethodData m : lambdaClass.getMethods()) {
                if (!"invoke".equals(m.getMethodName())
                        || !m.getParamTypeNames().equals(Arrays.asList("java.lang.Object"))
                        || !"java.lang.Object".equals(m.getReturnTypeName())) continue;
                HashSet<String> enumReads = new HashSet<>();
                HashSet<String> vmReads = new HashSet<>();
                for (UsingFieldData use : m.getUsingFields()) {
                    if (!use.getUsingType().isRead()) continue;
                    FieldData f = use.getField();
                    if (enumType.equals(f.getClassName()) && enumType.equals(f.getTypeName())) {
                        enumReads.add(f.getFieldName());
                    } else if (vmOwner.equals(f.getClassName()) && liveDataType.equals(f.getTypeName())) {
                        vmReads.add(f.getFieldName());
                    }
                }
                if (enumReads.size() != 4 || vmReads.size() < 4) continue;
                boolean hasAdd = false, hasAnd = false;
                for (MethodData call : m.getInvokes()) {
                    if (!Modifier.isStatic(call.getModifiers()) && "void".equals(call.getReturnTypeName())
                            && call.getParamTypeNames().equals(Arrays.asList(liveDataType, "java.lang.Object"))) {
                        hasAdd = true;
                    }
                    if (Modifier.isStatic(call.getModifiers()) && liveDataType.equals(call.getReturnTypeName())
                            && call.getParamTypeNames().equals(Arrays.asList(liveDataType, liveDataType))) {
                        hasAnd = true;
                    }
                }
                if (hasAdd && hasAnd) prioCandidates.put(m.getDescriptor(), m);
            }
        }
        MethodData prio = one("railWidgetPriorityBuilder", new ArrayList<>(prioCandidates.values()));
        Map<String, MethodData> ruleAdds = new LinkedHashMap<>();
        Map<String, MethodData> booleanAnds = new LinkedHashMap<>();
        for (MethodData call : prio.getInvokes()) {
            if (!Modifier.isStatic(call.getModifiers()) && "void".equals(call.getReturnTypeName())
                    && call.getParamTypeNames().equals(Arrays.asList(liveDataType, "java.lang.Object"))) {
                ruleAdds.put(call.getDescriptor(), call);
            }
            if (Modifier.isStatic(call.getModifiers()) && liveDataType.equals(call.getReturnTypeName())
                    && call.getParamTypeNames().equals(Arrays.asList(liveDataType, liveDataType))) {
                booleanAnds.put(call.getDescriptor(), call);
            }
        }
        MethodData ruleAdd = one("railWidgetRuleAdd", new ArrayList<>(ruleAdds.values()));
        MethodData booleanAnd = one("liveDataBooleanAnd", new ArrayList<>(booleanAnds.values()));

        ClassData builderClassData = ruleAdd.getDeclaredClass();
        List<FieldData> builderListFields = new ArrayList<>();
        if (builderClassData != null) {
            for (FieldData f : builderClassData.getFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && "java.lang.Object".equals(f.getTypeName())) {
                    builderListFields.add(f);
                }
            }
        }
        if (builderListFields.size() != 1) {
            throw new IllegalStateException("railWidgetBuilderListField ambiguous: " + builderListFields.size());
        }

        Map<String, MethodData> pairCtors = new LinkedHashMap<>();
        for (MethodData call : ruleAdd.getInvokes()) {
            if (call.isConstructor()
                    && call.getParamTypeNames().equals(Arrays.asList("java.lang.Object", "java.lang.Object"))) {
                pairCtors.put(call.getDescriptor(), call);
            }
        }
        MethodData pairCtorData = one("railWidgetPairCtor", new ArrayList<>(pairCtors.values()));

        List<ClassData> mldClasses = new ArrayList<>();
        for (ClassData cls : dex.findClass(FindClass.create().matcher(
                ClassMatcher.create().superClass(liveDataType)))) {
            List<MethodData> ms = cls.getMethods();
            if (ms.size() != 2) continue;
            boolean hasZero = false, hasObj = false;
            for (MethodData m : ms) {
                if (!m.isConstructor()) continue;
                if (m.getParamCount() == 0) hasZero = true;
                else if (m.getParamTypeNames().equals(Arrays.asList("java.lang.Object"))) hasObj = true;
            }
            if (hasZero && hasObj) mldClasses.add(cls);
        }
        if (mldClasses.size() != 1) {
            throw new IllegalStateException("railWidgetMutableLiveData ambiguous: " + mldClasses.size());
        }

        ClassData liveDataClass = dex.getClassData(liveDataType);
        List<MethodData> getVals = new ArrayList<>(), setVals = new ArrayList<>();
        if (liveDataClass != null) {
            for (MethodData m : liveDataClass.getMethods()) {
                if (Modifier.isStatic(m.getModifiers())) continue;
                if (m.getParamCount() == 0 && "java.lang.Object".equals(m.getReturnTypeName())) {
                    getVals.add(m);
                } else if (m.getParamTypeNames().equals(Arrays.asList("java.lang.Object"))
                        && "void".equals(m.getReturnTypeName()) && m.getUsingStrings().contains("setValue")) {
                    setVals.add(m);
                }
            }
        }
        MethodData getValData = one("liveDataGetValue", getVals);
        MethodData setValData = one("liveDataSetValue", setVals);

        Class<?> enumClass = Class.forName(enumType, false, loader);
        Object inactiveEnum = findInactiveEnumConstant(enumClass);
        Object mediaEnum = findMediaEnumConstant(enumClass);
        if (inactiveEnum == null) throw new IllegalStateException("RailWidgetType.INACTIVE missing");
        if (mediaEnum == null) throw new IllegalStateException("RailWidgetType.MEDIA missing");

        // Resolve read-only rail orientation observers + vertical-rail widget render gate (never hooked).
        List<MethodData> vertFocusHits = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create()
                .usingStrings("VerticalRailWidget area focused"))) {
            if (candidate.getUsingStrings().contains("VerticalRailWidget area focused")) {
                vertFocusHits.add(candidate);
            }
        }
        MethodData vertFocus = oneOrAbsent("vertRailFocusOwner", vertFocusHits);
        String vertOwner = vertFocus.getClassName();
        List<MethodData> vertEntries = new ArrayList<>(), horizEntries = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create().returnType("void"))) {
            if (!Modifier.isStatic(candidate.getModifiers()) || candidate.isConstructor()) continue;
            List<String> params = candidate.getParamTypeNames();
            if (params.size() < 9 || !params.contains(vmOwner)) continue;
            if (vertOwner.equals(candidate.getClassName())) vertEntries.add(candidate);
            else horizEntries.add(candidate);
        }
        MethodData vertEntryData = one("railVertEntry", vertEntries);
        MethodData horizEntryData = one("railHorizEntry", horizEntries);
        String cfgType = vertEntryData.getParamTypeNames().get(2);
        if (cfgType == null || !cfgType.equals(horizEntryData.getParamTypeNames().get(2))) {
            throw new IllegalStateException("railUiConfigParam mismatch: vert=" + cfgType
                    + " horiz=" + horizEntryData.getParamTypeNames().get(2));
        }

        MethodData flag1Data = resolveStaticFlagGetter(dex, "vertRailWidgetFlagGetter",
                "SystemUi__vertical_rail_widget_enabled");
        MethodData flag2Data = resolveStaticFlagGetter(dex, "vertRailWidgetAllFlagGetter",
                "SystemUi__vertical_rail_widget_enabled_all");
        Map<String, MethodData> flag1Callers = new LinkedHashMap<>();
        for (MethodData c : flag1Data.getCallers()) flag1Callers.put(c.getDescriptor(), c);
        HashSet<String> flag2Callers = new HashSet<>();
        for (MethodData c : flag2Data.getCallers()) flag2Callers.add(c.getDescriptor());
        List<MethodData> gateCandidates = new ArrayList<>();
        for (Map.Entry<String, MethodData> entry : flag1Callers.entrySet()) {
            if (!flag2Callers.contains(entry.getKey())) continue;
            if (!readBooleanFieldsOfOwner(entry.getValue(), cfgType).isEmpty()) {
                gateCandidates.add(entry.getValue());
            }
        }
        MethodData gateData = one("vertRailWidgetGate", gateCandidates);
        Map<String, FieldData> gateCfgBools = readBooleanFieldsOfOwner(gateData, cfgType);
        Map<String, FieldData> horizCfgBools = readBooleanFieldsOfOwner(horizEntryData, cfgType);
        List<FieldData> heroFields = new ArrayList<>();
        for (Map.Entry<String, FieldData> entry : gateCfgBools.entrySet()) {
            if (horizCfgBools.containsKey(entry.getKey())) heroFields.add(entry.getValue());
        }
        if (heroFields.size() != 1) {
            throw new IllegalStateException("railHeroLayoutField ambiguous: " + heroFields.size());
        }

        Class<?> vmClass = Class.forName(vmOwner, false, loader);
        Class<?> builderClass = Class.forName(ruleAdd.getClassName(), false, loader);
        Field builderListField = builderListFields.get(0).getFieldInstance(loader);
        builderListField.setAccessible(true);
        Class<?> pairClass = Class.forName(pairCtorData.getClassName(), false, loader);
        Constructor<?> pairCtor = pairCtorData.getConstructorInstance(loader);
        pairCtor.setAccessible(true);
        Field[] pairFields = identifyPairFields(pairClass, pairCtor);
        Class<?> mldClass = Class.forName(mldClasses.get(0).getName(), false, loader);
        Constructor<?> mldCtor = mldClass.getDeclaredConstructor(Object.class);
        mldCtor.setAccessible(true);
        Field heroLayoutField = heroFields.get(0).getFieldInstance(loader);
        heroLayoutField.setAccessible(true);

        result.railWidgetVmClass = vmClass;
        result.railWidgetPriorityBuilder = reflective(prio, loader);
        result.railWidgetBuilderClass = builderClass;
        result.railWidgetBuilderListField = builderListField;
        result.railWidgetPairClass = pairClass;
        result.railWidgetPairCtor = pairCtor;
        result.railWidgetPairFirst = pairFields[0];
        result.railWidgetPairSecond = pairFields[1];
        result.railWidgetMutableLiveDataCtor = mldCtor;
        result.liveDataGetValue = reflective(getValData, loader);
        result.liveDataSetValue = reflective(setValData, loader);
        result.liveDataBooleanAnd = reflective(booleanAnd, loader);
        result.railWidgetTypeEnum = enumClass;
        result.railWidgetTypeInactive = inactiveEnum;
        result.railWidgetTypeMedia = mediaEnum;
        result.railHorizEntry = reflective(horizEntryData, loader);
        result.railVertEntry = reflective(vertEntryData, loader);
        result.railHeroLayoutField = heroLayoutField;
        result.vertRailWidgetFlagGetter = reflective(flag1Data, loader);
        result.vertRailWidgetAllFlagGetter = reflective(flag2Data, loader);
        result.diagnostics.put("railWidgetPriorityBuilder", prio.getDescriptor());
        result.diagnostics.put("liveDataBooleanAnd", booleanAnd.getDescriptor());
        result.diagnostics.put("railVertEntry", vertEntryData.getDescriptor());
        result.diagnostics.put("railHorizEntry", horizEntryData.getDescriptor());
        result.diagnostics.put("vertRailWidgetFlagGetter", flag1Data.getDescriptor());
        result.diagnostics.put("vertRailWidgetAllFlagGetter", flag2Data.getDescriptor());
        result.diagnostics.put("railHeroLayoutField", heroFields.get(0).getDescriptor());
    }

    private static MethodData resolveStaticFlagGetter(DexKitBridge dex, String anchorName,
                                                      String flagStr) throws Exception {
        List<MethodData> rawHits = new ArrayList<>();
        for (MethodData candidate : find(dex, MethodMatcher.create()
                .usingStrings(flagStr).paramCount(0).returnType("boolean"))) {
            if (!candidate.isConstructor() && candidate.getUsingStrings().contains(flagStr)) {
                rawHits.add(candidate);
            }
        }
        MethodData raw = one(anchorName + "Raw", rawHits);
        if (Modifier.isStatic(raw.getModifiers())) {
            return raw;
        }
        ClassData owner = raw.getDeclaredClass();
        List<MethodData> ifaceMethods = new ArrayList<>();
        if (owner != null) {
            for (ClassData iface : owner.getInterfaces()) {
                for (MethodData m : iface.getMethods()) {
                    if (raw.getMethodName().equals(m.getMethodName())
                            && m.getParamCount() == 0 && "boolean".equals(m.getReturnTypeName())) {
                        ifaceMethods.add(m);
                    }
                }
            }
        }
        MethodData ifaceMethod = one(anchorName + "Iface", ifaceMethods);
        List<MethodData> staticWrappers = new ArrayList<>();
        for (MethodData caller : ifaceMethod.getCallers()) {
            if (Modifier.isStatic(caller.getModifiers()) && caller.getParamCount() == 0
                    && "boolean".equals(caller.getReturnTypeName())) {
                staticWrappers.add(caller);
            }
        }
        return one(anchorName, staticWrappers);
    }

    private static Map<String, FieldData> readBooleanFieldsOfOwner(MethodData method, String ownerType) {
        Map<String, FieldData> out = new LinkedHashMap<>();
        if (method == null || ownerType == null) return out;
        for (UsingFieldData use : method.getUsingFields()) {
            if (!use.getUsingType().isRead()) continue;
            FieldData f = use.getField();
            if (ownerType.equals(f.getClassName()) && "boolean".equals(f.getTypeName())) {
                out.put(f.getFieldName(), f);
            }
        }
        return out;
    }

    private static int countInstanceFieldsOfType(ClassData owner, String typeName) {
        if (owner == null || typeName == null) return 0;
        int count = 0;
        for (FieldData field : owner.getFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && typeName.equals(field.getTypeName())) count++;
        }
        return count;
    }
}
