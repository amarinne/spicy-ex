package com.eza.spicyex.auto;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class AutoSymbolCacheTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    public static final class FakeWeatherVm {
        public Object temperature;
        public FakeWeatherVm() {}
    }

    public static final class FakePadding {
        public final float l, t, r, b;
        public FakePadding(float l, float t, float r, float b) { this.l = l; this.t = t; this.r = r; this.b = b; }
    }

    public static final class FakeFloatState {
        public float value;
        public FakeFloatState(float v) { value = v; }
        public float read() { return value; }
        public void write(float v) { value = v; }
    }

    public static final class FakeHost {
        public static final Object NAV_CARD = new Object();
        public static final Object WEATHER_CARD = new Object();
        public static final Object TEXT_ALIGN = new Object();
        public static final Object HORIZ_ALIGN = new Object();
        public static final Object NO_OP = new Object();
        public static final Object EMPTY_MOD = new Object();
        public Object payloadCard;
        public Object[] slots;
        public Object table;
        public long sizeValue;
        public Object observerCallback;
        public Object badgeIcon;

        public static void weatherRenderer(Object a, Object b, Object c, int d) {}
        public static void weatherCaller(Object a, Object b, int c) {}
        public static void dashboardLayout(boolean a, Object b, Object c, boolean d, Object e, Object f, Object g, int h, int i) {}
        public static Object dashboardCardsRead(Object a) { return null; }
        public static void mediaComposeEntry(Object a) {}
        public static void mediaArtwork(Object a) {}
        public static Object mediaArtworkContent(Object a, Object b, Object c) { return null; }
        public static Object mediaArtworkModifier(Object a, Object b) { return null; }
        public static Object graphicsLayer9(Object m, float a, float b, float c, float d, Object s, boolean cl, int st, int mask) { return m; }
        public static Object graphicsLayer10(Object m, float a, float b, float c, float d, float e, Object s, boolean cl, int st, int mask) { return m; }
        public static void slot21(Object p0, Object p1, Object p2, Object p3, long p4, float p5,
                                  boolean p6, boolean p7, boolean p8, boolean p9, Object p10, Object p11,
                                  Object p12, float p13, boolean p14, boolean p15, Object p16, Object p17,
                                  int p18, int p19, int p20) {}
        public static void slot22(Object p0, Object p1, Object p2, Object p3, long p4, float p5,
                                  boolean p6, boolean p7, boolean p8, boolean p9, Object p10, Object p11,
                                  Object p12, float p13, boolean p14, boolean p15, Object p16, Object p17,
                                  Object p18, int p19, int p20, int p21) {}
        public static void slot24(Object p0, Object p1, Object p2, Object p3, long p4, float p5,
                                  boolean p6, boolean p7, boolean p8, boolean p9, Object p10, Object p11,
                                  Object p12, float p13, boolean p14, boolean p15, Object p16, Object p17,
                                  boolean p18, Object p19, Object p20, int p21, int p22, int p23) {}
        public static void mediaTextContainer15(Object p0, Object p1, Object p2, float p3, Object p4,
                                                boolean p5, Object p6, Object p7, Object p8, boolean p9,
                                                Object p10, Object p11, int p12, int p13, int p14) {}
        public static void mediaTextContainer16(Object p0, Object p1, Object p2, float p3, Object p4,
                                                boolean p5, Object p6, Object p7, Object p8, boolean p9,
                                                Object p10, float p11, Object p12, int p13, int p14, int p15) {}
        public static Object fillContent(Object a, float b) { return a; }
        public static Object columnWeight(Object a, float b, boolean c) { return a; }
        public static Object wrapHeight(Object a, Object b, boolean c) { return a; }
        public Object currentScope() { return this; }
        public void invalidateScope() {}
        public void markScopeUsed() {}
        public static void androidViewEmitter(Object a, Object b, Object c, Object d, int e, int f) {}
        public static Object weatherSizeModifier(Object a, Object b) { return a; }
        public boolean weatherModifierAll(Object a) { return true; }
        public void mediaModelDump() {}
        public Object mediaObservableRead() { return null; }
        public Object mediaModelGetter() { return null; }
        public static void fullDispatcher(float a, float b, Object c, Object d, Object e, int f) {}
        public static void fullContent(Object a) {}
        public static void fullArtwork(Object a) {}
        public static void fullProgress(Object a) {}
        public static void mediaThumbnail(Object a) {}
        public Object mediaBadgeContent(Object a, Object b, Object c) { return null; }
        public static Object mediaBadgeListRead(Object a) { return null; }
        public Object explicitBadgeProducer(Object a) { return null; }
        public Object fullBadgePainter(int a, Object b, int c) { return null; }
        public static Object fullBadgeDrawable(Object a, Object b, Object c) { return null; }
        public Object carIconRead() { return null; }
        public int iconResourceId() { return 0; }
        public String iconResourcePackage() { return ""; }
        public static Object coolwalkSchemeReader(Object composer) { return null; }
        public boolean coolwalkIsDark() { return false; }
        public long coolwalkSurface() { return 0L; }
        public long coolwalkOnSurface() { return 0L; }
        public long coolwalkTextPrimary() { return 0L; }
        public long coolwalkTextSecondary() { return 0L; }
        public static Object templateSchemeReader(Object composer) { return null; }
        public boolean templateIsDark() { return false; }
        public long templateSurface() { return 0L; }
        public long templateOnSurface() { return 0L; }
        public long templateTextPrimary() { return 0L; }
        public long templateTextSecondary() { return 0L; }
        public static int colorToArgb(long packed) { return 0; }
        public static void cardBodyTall(Object a, Object b, Object c, Object d, long e, float f,
                                        Object g, int h, int i, int j, int k) {}
        public static void cardBodyWide(Object a, Object b, Object c, Object d, long e, float f,
                                        Object g, int h, int i, int j, int k) {}
        public static void cardBodyNormal(Object a, Object b, Object c, Object d, long e, float f,
                                          Object g, int h, int i, int j, int k) {}
        public static void mediaPrimaryTarget(Object a, Object b, Object c, Object d, Object e, Object f, int g, int h) {}
        public Object railWidgetPriorityBuilder(Object builder) { return null; }
        public Object railWidgetBuilderList;
        public Object liveDataGetValue() { return null; }
        public void liveDataSetValue(Object v) {}
        public static Object liveDataBooleanAnd(Object a, Object b) { return a; }
        public static void railHorizEntry(Object a, Object b, Object c, Object d, Object e, Object f, Object g, Object h, Object i) {}
        public static void railVertEntry(Object a, Object b, Object c, Object d, Object e, Object f, Object g, Object h, Object i) {}
        public boolean railHeroLayout;
        public static boolean vertRailWidgetFlag() { return false; }
        public static boolean vertRailWidgetAllFlag() { return false; }
    }

    public static final class FakeMld {
        public final Object value;
        public FakeMld() { this(null); }
        public FakeMld(Object value) { this.value = value; }
    }

    public static final class FakePair {
        public final Object a, b;
        public FakePair(Object a, Object b) { this.a = a; this.b = b; }
    }

    public enum FakeRailType { INACTIVE, NAVIGATION, IN_CALL, MEDIA }

    private AndroidAutoResolver.Results sampleResults(boolean gearhead181) throws Exception {
        return sampleResults(gearhead181 ? 22 : 21);
    }

    private AndroidAutoResolver.Results sampleResults(int slotArity) throws Exception {
        boolean hasHorizontal = slotArity >= 22;
        AndroidAutoResolver.Results r = new AndroidAutoResolver.Results();
        r.weatherRenderer = FakeHost.class.getDeclaredMethod("weatherRenderer", Object.class, Object.class, Object.class, int.class);
        r.weatherCallers = new java.lang.reflect.Method[]{
                FakeHost.class.getDeclaredMethod("weatherCaller", Object.class, Object.class, int.class)};
        r.weatherViewModel = FakeWeatherVm.class;
        r.dashboardDispatcher = FakeHost.class.getDeclaredMethod("weatherCaller", Object.class, Object.class, int.class);
        r.dashboardLayout = FakeHost.class.getDeclaredMethod("dashboardLayout",
                boolean.class, Object.class, Object.class, boolean.class, Object.class, Object.class, Object.class, int.class, int.class);
        r.dashboardCardsRead = FakeHost.class.getDeclaredMethod("dashboardCardsRead", Object.class);
        r.navigationSuggestionCardField = FakeHost.class.getDeclaredField("NAV_CARD");
        r.navigationSuggestionCard = FakeHost.NAV_CARD;
        r.weatherCardField = FakeHost.class.getDeclaredField("WEATHER_CARD");
        r.weatherCard = FakeHost.WEATHER_CARD;
        r.dashboardCardPayloadField = FakeHost.class.getDeclaredField("payloadCard");
        r.mediaComposeEntry = FakeHost.class.getDeclaredMethod("mediaComposeEntry", Object.class);
        r.mediaArtwork = FakeHost.class.getDeclaredMethod("mediaArtwork", Object.class);
        r.mediaArtworkContent = FakeHost.class.getDeclaredMethod("mediaArtworkContent", Object.class, Object.class, Object.class);
        r.mediaArtworkModifier = FakeHost.class.getDeclaredMethod("mediaArtworkModifier", Object.class, Object.class);
        r.graphicsLayer = hasHorizontal
                ? FakeHost.class.getDeclaredMethod("graphicsLayer9",
                        Object.class, float.class, float.class, float.class, float.class, Object.class, boolean.class, int.class, int.class)
                : FakeHost.class.getDeclaredMethod("graphicsLayer10",
                        Object.class, float.class, float.class, float.class, float.class, float.class, Object.class, boolean.class, int.class, int.class);
        r.floatStateConstructor = FakeFloatState.class.getDeclaredConstructor(float.class);
        r.floatStateRead = FakeFloatState.class.getDeclaredMethod("read");
        r.floatStateWrite = FakeFloatState.class.getDeclaredMethod("write", float.class);
        if (slotArity == 24) {
            r.mediaContentSlot = FakeHost.class.getDeclaredMethod("slot24",
                    Object.class, Object.class, Object.class, Object.class, long.class, float.class,
                    boolean.class, boolean.class, boolean.class, boolean.class, Object.class, Object.class,
                    Object.class, float.class, boolean.class, boolean.class, Object.class, Object.class,
                    boolean.class, Object.class, Object.class, int.class, int.class, int.class);
            r.mediaTextContainer = FakeHost.class.getDeclaredMethod("mediaTextContainer16",
                    Object.class, Object.class, Object.class, float.class, Object.class,
                    boolean.class, Object.class, Object.class, Object.class, boolean.class,
                    Object.class, float.class, Object.class, int.class, int.class, int.class);
        } else if (slotArity == 22) {
            r.mediaContentSlot = FakeHost.class.getDeclaredMethod("slot22",
                    Object.class, Object.class, Object.class, Object.class, long.class, float.class,
                    boolean.class, boolean.class, boolean.class, boolean.class, Object.class, Object.class,
                    Object.class, float.class, boolean.class, boolean.class, Object.class, Object.class,
                    Object.class, int.class, int.class, int.class);
            r.mediaTextContainer = FakeHost.class.getDeclaredMethod("mediaTextContainer15",
                    Object.class, Object.class, Object.class, float.class, Object.class,
                    boolean.class, Object.class, Object.class, Object.class, boolean.class,
                    Object.class, Object.class, int.class, int.class, int.class);
        } else {
            r.mediaContentSlot = FakeHost.class.getDeclaredMethod("slot21",
                    Object.class, Object.class, Object.class, Object.class, long.class, float.class,
                    boolean.class, boolean.class, boolean.class, boolean.class, Object.class, Object.class,
                    Object.class, float.class, boolean.class, boolean.class, Object.class, Object.class,
                    int.class, int.class, int.class);
            r.mediaTextContainer = FakeHost.class.getDeclaredMethod("mediaTextContainer15",
                    Object.class, Object.class, Object.class, float.class, Object.class,
                    boolean.class, Object.class, Object.class, Object.class, boolean.class,
                    Object.class, Object.class, int.class, int.class, int.class);
        }
        r.mediaTextAlignmentField = FakeHost.class.getDeclaredField("TEXT_ALIGN");
        r.mediaTextAlignment = FakeHost.TEXT_ALIGN;
        if (hasHorizontal) {
            r.mediaHorizontalAlignmentField = FakeHost.class.getDeclaredField("HORIZ_ALIGN");
            r.mediaHorizontalAlignment = FakeHost.HORIZ_ALIGN;
        }
        r.mediaPaddingConstructor = FakePadding.class.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        r.zeroMediaPadding = new FakePadding(0f, 0f, 0f, 0f);
        r.fillContentModifier = FakeHost.class.getDeclaredMethod("fillContent", Object.class, float.class);
        r.columnWeightModifier = FakeHost.class.getDeclaredMethod("columnWeight", Object.class, float.class, boolean.class);
        r.mediaWrapHeightModifier = FakeHost.class.getDeclaredMethod("wrapHeight", Object.class, Object.class, boolean.class);
        r.currentScope = FakeHost.class.getDeclaredMethod("currentScope");
        r.invalidateScope = FakeHost.class.getDeclaredMethod("invalidateScope");
        r.markScopeUsed = FakeHost.class.getDeclaredMethod("markScopeUsed");
        r.compositionTables = new java.lang.reflect.Field[]{FakeHost.class.getDeclaredField("table")};
        r.compositionSlots = FakeHost.class.getDeclaredField("slots");
        r.androidViewEmitter = FakeHost.class.getDeclaredMethod("androidViewEmitter",
                Object.class, Object.class, Object.class, Object.class, int.class, int.class);
        r.androidViewNoOpField = FakeHost.class.getDeclaredField("NO_OP");
        r.androidViewNoOp = FakeHost.NO_OP;
        r.emptyModifierField = FakeHost.class.getDeclaredField("EMPTY_MOD");
        r.emptyModifier = FakeHost.EMPTY_MOD;
        r.weatherSizeModifier = FakeHost.class.getDeclaredMethod("weatherSizeModifier", Object.class, Object.class);
        r.weatherSizeValue = FakeHost.class.getDeclaredField("sizeValue");
        r.weatherObserverCallback = FakeHost.class.getDeclaredField("observerCallback");
        r.weatherModifierAll = FakeHost.class.getDeclaredMethod("weatherModifierAll", Object.class);
        r.mediaModelDump = FakeHost.class.getDeclaredMethod("mediaModelDump");
        r.mediaObservableRead = FakeHost.class.getDeclaredMethod("mediaObservableRead");
        r.mediaModelGetters = new java.lang.reflect.Method[]{FakeHost.class.getDeclaredMethod("mediaModelGetter")};
        r.fullMediaDispatcher = FakeHost.class.getDeclaredMethod("fullDispatcher",
                float.class, float.class, Object.class, Object.class, Object.class, int.class);
        r.fullMediaContent = new java.lang.reflect.Method[]{FakeHost.class.getDeclaredMethod("fullContent", Object.class)};
        r.fullMediaArtwork = new java.lang.reflect.Method[]{FakeHost.class.getDeclaredMethod("fullArtwork", Object.class)};
        r.fullMediaProgress = FakeHost.class.getDeclaredMethod("fullProgress", Object.class);
        r.mediaThumbnail = FakeHost.class.getDeclaredMethod("mediaThumbnail", Object.class);
        r.mediaBadgeContent = FakeHost.class.getDeclaredMethod("mediaBadgeContent", Object.class, Object.class, Object.class);
        r.mediaBadgeListRead = FakeHost.class.getDeclaredMethod("mediaBadgeListRead", Object.class);
        r.explicitBadgeProducer = FakeHost.class.getDeclaredMethod("explicitBadgeProducer", Object.class);
        r.mediaBadgeTextScope = FakeHost.class;
        r.fullBadgePainter = FakeHost.class.getDeclaredMethod("fullBadgePainter", int.class, Object.class, int.class);
        r.fullBadgeDrawable = FakeHost.class.getDeclaredMethod("fullBadgeDrawable", Object.class, Object.class, Object.class);
        r.carIconRead = FakeHost.class.getDeclaredMethod("carIconRead");
        r.iconResourceId = FakeHost.class.getDeclaredMethod("iconResourceId");
        r.iconResourcePackage = FakeHost.class.getDeclaredMethod("iconResourcePackage");
        r.fullBadgeIcon = FakeHost.class.getDeclaredField("badgeIcon");
        r.coolwalkSchemeReader = FakeHost.class.getDeclaredMethod("coolwalkSchemeReader", Object.class);
        r.coolwalkIsDark = FakeHost.class.getDeclaredMethod("coolwalkIsDark");
        r.coolwalkSurface = FakeHost.class.getDeclaredMethod("coolwalkSurface");
        r.coolwalkOnSurface = FakeHost.class.getDeclaredMethod("coolwalkOnSurface");
        r.coolwalkTextPrimary = FakeHost.class.getDeclaredMethod("coolwalkTextPrimary");
        r.coolwalkTextSecondary = FakeHost.class.getDeclaredMethod("coolwalkTextSecondary");
        r.templateSchemeReader = FakeHost.class.getDeclaredMethod("templateSchemeReader", Object.class);
        r.templateIsDark = FakeHost.class.getDeclaredMethod("templateIsDark");
        r.templateSurface = FakeHost.class.getDeclaredMethod("templateSurface");
        r.templateOnSurface = FakeHost.class.getDeclaredMethod("templateOnSurface");
        r.templateTextPrimary = FakeHost.class.getDeclaredMethod("templateTextPrimary");
        r.templateTextSecondary = FakeHost.class.getDeclaredMethod("templateTextSecondary");
        r.colorToArgb = FakeHost.class.getDeclaredMethod("colorToArgb", long.class);
        r.mediaCardBodies = new java.lang.reflect.Method[]{
                FakeHost.class.getDeclaredMethod("cardBodyTall", Object.class, Object.class, Object.class,
                        Object.class, long.class, float.class, Object.class, int.class, int.class, int.class, int.class),
                FakeHost.class.getDeclaredMethod("cardBodyWide", Object.class, Object.class, Object.class,
                        Object.class, long.class, float.class, Object.class, int.class, int.class, int.class, int.class),
                FakeHost.class.getDeclaredMethod("cardBodyNormal", Object.class, Object.class, Object.class,
                        Object.class, long.class, float.class, Object.class, int.class, int.class, int.class, int.class)
        };
        r.mediaPrimaryTarget = FakeHost.class.getDeclaredMethod("mediaPrimaryTarget",
                Object.class, Object.class, Object.class, Object.class, Object.class, Object.class, int.class, int.class);
        r.railWidgetVmClass = FakeHost.class;
        r.railWidgetPriorityBuilder = FakeHost.class.getDeclaredMethod("railWidgetPriorityBuilder", Object.class);
        r.railWidgetBuilderClass = FakeHost.class;
        r.railWidgetBuilderListField = FakeHost.class.getDeclaredField("railWidgetBuilderList");
        r.railWidgetPairClass = FakePair.class;
        r.railWidgetPairCtor = FakePair.class.getDeclaredConstructor(Object.class, Object.class);
        r.railWidgetPairFirst = FakePair.class.getDeclaredField("a");
        r.railWidgetPairSecond = FakePair.class.getDeclaredField("b");
        r.railWidgetMutableLiveDataCtor = FakeMld.class.getDeclaredConstructor(Object.class);
        r.liveDataGetValue = FakeHost.class.getDeclaredMethod("liveDataGetValue");
        r.liveDataSetValue = FakeHost.class.getDeclaredMethod("liveDataSetValue", Object.class);
        r.liveDataBooleanAnd = FakeHost.class.getDeclaredMethod("liveDataBooleanAnd", Object.class, Object.class);
        r.railWidgetTypeEnum = FakeRailType.class;
        r.railWidgetTypeInactive = FakeRailType.INACTIVE;
        r.railWidgetTypeMedia = FakeRailType.MEDIA;
        r.railHorizEntry = FakeHost.class.getDeclaredMethod("railHorizEntry",
                Object.class, Object.class, Object.class, Object.class, Object.class,
                Object.class, Object.class, Object.class, Object.class);
        r.railVertEntry = FakeHost.class.getDeclaredMethod("railVertEntry",
                Object.class, Object.class, Object.class, Object.class, Object.class,
                Object.class, Object.class, Object.class, Object.class);
        r.railHeroLayoutField = FakeHost.class.getDeclaredField("railHeroLayout");
        r.vertRailWidgetFlagGetter = FakeHost.class.getDeclaredMethod("vertRailWidgetFlag");
        r.vertRailWidgetAllFlagGetter = FakeHost.class.getDeclaredMethod("vertRailWidgetAllFlag");
        // Informational diagnostics must not block caching.
        r.diagnostics.put("legacyWeatherUnresolved", "No unique model-owned legacy entry");
        return r;
    }

    private AndroidAutoResolver.Results cieloOnlyResults(int slotArity) throws Exception {
        AndroidAutoResolver.Results r = sampleResults(slotArity);
        r.weatherRenderer = null;
        r.legacyWeatherRenderer = null;
        r.weatherCallers = new java.lang.reflect.Method[0];
        r.weatherViewModel = null;
        r.dashboardDispatcher = null;
        r.dashboardLayout = null;
        r.dashboardCardsRead = null;
        r.navigationSuggestionCardField = null;
        r.navigationSuggestionCard = null;
        r.weatherCardField = null;
        r.weatherCard = null;
        r.dashboardCardPayloadField = null;
        r.compositionTables = new java.lang.reflect.Field[0];
        r.compositionSlots = null;
        r.weatherSizeModifier = null;
        r.weatherSizeValue = null;
        r.weatherObserverCallback = null;
        r.weatherModifierAll = null;
        r.coolwalkSchemeReader = null;
        r.coolwalkIsDark = null;
        r.coolwalkSurface = null;
        r.coolwalkOnSurface = null;
        r.coolwalkTextPrimary = null;
        r.coolwalkTextSecondary = null;
        r.diagnostics.clear();
        r.diagnostics.put("weatherAbsent", "weatherManager: expected one match, got 0");
        r.diagnostics.put("dashboardCardsAbsent", "dashboardLayout: expected one match, got 0");
        r.diagnostics.put("compositionRecoveryAbsent", "compositionSlotReader: expected one match, got 0");
        r.diagnostics.put("weatherGeometryAbsent", "sizeObserverNode: expected one match, got 0");
        r.diagnostics.put("coolwalkThemeUnresolved", "coolwalkColorScheme: expected one match, got 0");
        return r;
    }

    @Test public void roundTripPreservesAllSymbolsForGearheadPre181And181And183() throws Exception {
        for (int arity : new int[]{21, 22, 24}) {
            File file = new File(temp.getRoot(), "cache-" + arity + ".properties");
            String id = "resolver=1|gearhead|" + arity;
            AndroidAutoResolver.Results original = sampleResults(arity);
            assertTrue(AutoSymbolCache.save(file, id, original));

            AndroidAutoResolver.Results loaded = AutoSymbolCache.load(file, id, getClass().getClassLoader());
            assertNotNull(loaded);
            assertTrue(loaded.fromCache);
            assertEquals("hit", loaded.diagnostics.get("symbolCache"));
            assertEquals(original.weatherRenderer, loaded.weatherRenderer);
            assertArrayEquals(original.weatherCallers, loaded.weatherCallers);
            assertEquals(original.weatherViewModel, loaded.weatherViewModel);
            assertSame(FakeHost.NAV_CARD, loaded.navigationSuggestionCard);
            assertEquals(original.mediaContentSlot, loaded.mediaContentSlot);
            assertEquals(original.mediaTextContainer, loaded.mediaTextContainer);
            assertEquals(original.graphicsLayer, loaded.graphicsLayer);
            assertSame(FakeHost.TEXT_ALIGN, loaded.mediaTextAlignment);
            if (arity >= 22) assertSame(FakeHost.HORIZ_ALIGN, loaded.mediaHorizontalAlignment);
            else assertNull(loaded.mediaHorizontalAlignment);
            assertTrue(loaded.zeroMediaPadding instanceof FakePadding);
            assertSame(FakeHost.NO_OP, loaded.androidViewNoOp);
            assertSame(FakeHost.EMPTY_MOD, loaded.emptyModifier);
            assertEquals(original.currentScope, loaded.currentScope);
            assertEquals(original.mediaBadgeContent, loaded.mediaBadgeContent);
            assertEquals(FakeHost.class, loaded.mediaBadgeTextScope);
            assertEquals(original.fullBadgePainter, loaded.fullBadgePainter);
            assertEquals(original.fullBadgeIcon, loaded.fullBadgeIcon);
            assertSame(FakeHost.WEATHER_CARD, loaded.weatherCard);
            assertEquals(original.dashboardCardPayloadField, loaded.dashboardCardPayloadField);
            assertEquals(original.coolwalkSchemeReader, loaded.coolwalkSchemeReader);
            assertEquals(original.templateSchemeReader, loaded.templateSchemeReader);
            assertEquals(original.colorToArgb, loaded.colorToArgb);
            assertArrayEquals(original.mediaCardBodies, loaded.mediaCardBodies);
            assertEquals(original.mediaPrimaryTarget, loaded.mediaPrimaryTarget);
            assertEquals(original.railWidgetPriorityBuilder, loaded.railWidgetPriorityBuilder);
            assertEquals(original.liveDataBooleanAnd, loaded.liveDataBooleanAnd);
            assertSame(FakeRailType.INACTIVE, loaded.railWidgetTypeInactive);
            assertSame(FakeRailType.MEDIA, loaded.railWidgetTypeMedia);
            assertEquals(original.railHorizEntry, loaded.railHorizEntry);
            assertEquals(original.railVertEntry, loaded.railVertEntry);
            assertEquals(original.railHeroLayoutField, loaded.railHeroLayoutField);
            assertEquals(original.vertRailWidgetFlagGetter, loaded.vertRailWidgetFlagGetter);
            assertEquals(original.vertRailWidgetAllFlagGetter, loaded.vertRailWidgetAllFlagGetter);
        }
    }

    @Test public void optionalThemeAndLayoutMissesDoNotInvalidateWorkingCache() throws Exception {
        String id = "resolver=" + AutoSymbolCache.RESOLVER_REVISION + "|gearhead|183";
        AndroidAutoResolver.Results noTheme = sampleResults(24);
        noTheme.coolwalkSchemeReader = null; noTheme.coolwalkIsDark = null;
        noTheme.coolwalkSurface = null; noTheme.coolwalkOnSurface = null;
        noTheme.coolwalkTextPrimary = null; noTheme.coolwalkTextSecondary = null;
        noTheme.templateSchemeReader = null; noTheme.templateIsDark = null;
        noTheme.templateSurface = null; noTheme.templateOnSurface = null;
        noTheme.templateTextPrimary = null; noTheme.templateTextSecondary = null;
        noTheme.colorToArgb = null;
        noTheme.weatherCardField = null; noTheme.weatherCard = null; noTheme.dashboardCardPayloadField = null;
        noTheme.diagnostics.put("themeUnresolved", "Simulated missing theme");
        noTheme.diagnostics.put("coolwalkThemeUnresolved", "Simulated missing coolwalk");
        noTheme.diagnostics.put("templateThemeUnresolved", "Simulated missing template");

        File file = new File(temp.getRoot(), "no-theme.properties");
        assertTrue("Missing optional theme/layout must still be cacheable", AutoSymbolCache.save(file, id, noTheme));
        AndroidAutoResolver.Results loaded = AutoSymbolCache.load(file, id, getClass().getClassLoader());
        assertNotNull(loaded);
        assertNull(loaded.coolwalkSchemeReader);
        assertNull(loaded.templateSchemeReader);
        assertNotNull(loaded.mediaContentSlot);
        assertNotNull(loaded.weatherRenderer);

        // A drifted optional theme method in an existing cache must isolate failure to theme only.
        File driftedTheme = new File(temp.getRoot(), "drifted-theme.properties");
        assertTrue(AutoSymbolCache.save(driftedTheme, id, sampleResults(24)));
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(driftedTheme)) { props.load(in); }
        props.setProperty("m.coolwalkSchemeReader", props.getProperty("m.coolwalkSchemeReader").replace("coolwalkSchemeReader", "goneMethod"));
        props.setProperty("m.colorToArgb", props.getProperty("m.colorToArgb").replace("colorToArgb", "goneColor"));
        try (FileOutputStream out = new FileOutputStream(driftedTheme)) { props.store(out, null); }

        AndroidAutoResolver.Results isolated = AutoSymbolCache.load(driftedTheme, id, getClass().getClassLoader());
        assertNotNull("Drifted optional theme must not discard working AA hooks", isolated);
        assertTrue("Cache file must stay intact on isolated optional drift", driftedTheme.exists());
        assertNull(isolated.coolwalkSchemeReader);
        assertNull(isolated.coolwalkIsDark);
        assertNull(isolated.colorToArgb);
        assertNotNull("Template theme remains intact when Coolwalk drifts", isolated.templateSchemeReader);
        assertNotNull(isolated.mediaContentSlot);
        assertNotNull(isolated.weatherRenderer);
    }

    @Test public void identityChangeMissesCache() throws Exception {
        File file = new File(temp.getRoot(), "version-bump.properties");
        assertTrue(AutoSymbolCache.save(file, "resolver=1|gearhead|181", sampleResults(true)));
        assertNull(AutoSymbolCache.load(file, "resolver=1|gearhead|182", getClass().getClassLoader()));
        assertTrue("Identity mismatch should leave file until replaced by fresh scan", file.exists());
    }

    @Test public void resolverRevisionInvalidatesStaleCacheEntries() throws Exception {
        assertEquals(8, AutoSymbolCache.RESOLVER_REVISION);
        String currentId = AutoSymbolCache.apkIdentity("/nonexistent/gearhead.apk", 1, 2);
        assertTrue(currentId.startsWith("resolver=" + AutoSymbolCache.RESOLVER_REVISION + "|"));
        String staleId = currentId.replace("resolver=" + AutoSymbolCache.RESOLVER_REVISION + "|", "resolver=1|");

        File file = new File(temp.getRoot(), "revision-bump.properties");
        assertTrue(AutoSymbolCache.save(file, staleId, sampleResults(true)));
        assertNull(AutoSymbolCache.load(file, currentId, getClass().getClassLoader()));
    }

    @Test public void corruptedOrDriftedSignatureRejectsAndDeletesCache() throws Exception {
        File file = new File(temp.getRoot(), "drifted.properties");
        String id = "resolver=1|gearhead|181";
        assertTrue(AutoSymbolCache.save(file, id, sampleResults(true)));

        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(file)) { props.load(in); }
        props.setProperty("m.weatherRenderer", props.getProperty("m.weatherRenderer").replace("weatherRenderer", "renamedMethod"));
        try (FileOutputStream out = new FileOutputStream(file)) { props.store(out, null); }

        assertNull(AutoSymbolCache.load(file, id, getClass().getClassLoader()));
        assertFalse("Corrupt/drifted cache entry must be removed", file.exists());
    }

    @Test public void incompleteOrBrokenResultsAreNeverCached() throws Exception {
        File file = new File(temp.getRoot(), "broken.properties");
        AndroidAutoResolver.Results broken = sampleResults(true);
        broken.diagnostics.put("mediaUnresolved", "mediaContentSlot: expected one match, got 0");
        assertFalse(AutoSymbolCache.save(file, "id", broken));
        assertFalse(file.exists());

        AndroidAutoResolver.Results missingHorizontal = sampleResults(true);
        missingHorizontal.mediaHorizontalAlignment = null;
        assertFalse(AutoSymbolCache.isCacheable(missingHorizontal));
    }

    @Test public void partialCacheRecordsMissingRequiredOrDependentGroupsAreRejected() throws Exception {
        String id = "resolver=" + AutoSymbolCache.RESOLVER_REVISION + "|gearhead|181";
        String[] strippedKeys = {
                "ma.fullMediaContent",
                "ma.fullMediaArtwork",
                "ma.weatherCallers",
                "fa.compositionTables",
                "m.fullBadgeDrawable"
        };
        for (String stripped : strippedKeys) {
            File file = new File(temp.getRoot(), "partial-" + stripped + ".properties");
            assertTrue(AutoSymbolCache.save(file, id, sampleResults(true)));
            Properties props = new Properties();
            try (FileInputStream in = new FileInputStream(file)) { props.load(in); }
            assertNotNull("Expected key " + stripped, props.remove(stripped));
            try (FileOutputStream out = new FileOutputStream(file)) { props.store(out, null); }
            assertNull("Partial cache missing " + stripped + " must be rejected",
                    AutoSymbolCache.load(file, id, getClass().getClassLoader()));
            assertFalse("Rejected partial cache missing " + stripped + " must be deleted", file.exists());
        }

        // Joint absence of composition recovery keys must also be rejected (cold discovery requires both).
        File missingCompRecovery = new File(temp.getRoot(), "partial-no-composition-recovery.properties");
        assertTrue(AutoSymbolCache.save(missingCompRecovery, id, sampleResults(true)));
        Properties compProps = new Properties();
        try (FileInputStream in = new FileInputStream(missingCompRecovery)) { compProps.load(in); }
        assertNotNull(compProps.remove("f.compositionSlots"));
        assertNotNull(compProps.remove("fa.compositionTables"));
        try (FileOutputStream out = new FileOutputStream(missingCompRecovery)) { compProps.store(out, null); }
        assertNull("Cache missing both compositionSlots and compositionTables must be rejected",
                AutoSymbolCache.load(missingCompRecovery, id, getClass().getClassLoader()));
        assertFalse(missingCompRecovery.exists());
    }

    @Test public void cieloOnlyWithoutCoolwalkIsCachedAndRoundTrips() throws Exception {
        String id = "resolver=" + AutoSymbolCache.RESOLVER_REVISION + "|gearhead|cielo-only";
        AndroidAutoResolver.Results cieloOnly = cieloOnlyResults(24);
        cieloOnly.fullBadgePainter = null;
        cieloOnly.fullBadgeDrawable = null;
        cieloOnly.fullBadgeIcon = null;
        cieloOnly.carIconRead = null;
        cieloOnly.iconResourceId = null;
        cieloOnly.iconResourcePackage = null;
        cieloOnly.diagnostics.put("fullBadgeAbsent", "fullBadgePainter: expected one match, got 0");

        File file = new File(temp.getRoot(), "cielo-only.properties");
        assertTrue("Cielo-only host without Coolwalk or fullBadge must be cacheable",
                AutoSymbolCache.save(file, id, cieloOnly));
        AndroidAutoResolver.Results loaded = AutoSymbolCache.load(file, id, getClass().getClassLoader());
        assertNotNull(loaded);
        assertTrue(loaded.fromCache);
        assertEquals("hit", loaded.diagnostics.get("symbolCache"));
        assertEquals("0", loaded.diagnostics.get("weatherCallerCount"));
        assertFalse(loaded.diagnostics.containsKey("weatherRenderer"));
        assertFalse(loaded.diagnostics.containsKey("dashboardLayout"));
        assertNotNull(loaded.diagnostics.get("mediaContentSlot"));
        assertNull(loaded.weatherRenderer);
        assertEquals(0, loaded.weatherCallers.length);
        assertNull(loaded.weatherViewModel);
        assertNull(loaded.dashboardDispatcher);
        assertNull(loaded.dashboardLayout);
        assertNull(loaded.navigationSuggestionCard);
        assertNull(loaded.compositionSlots);
        assertEquals(0, loaded.compositionTables.length);
        assertNull(loaded.weatherSizeModifier);
        assertNull(loaded.fullBadgePainter);
        assertEquals(cieloOnly.mediaComposeEntry, loaded.mediaComposeEntry);
        assertEquals(cieloOnly.mediaContentSlot, loaded.mediaContentSlot);
        assertEquals(cieloOnly.fullMediaDispatcher, loaded.fullMediaDispatcher);
        assertEquals(cieloOnly.androidViewEmitter, loaded.androidViewEmitter);
        assertEquals(cieloOnly.currentScope, loaded.currentScope);
        assertEquals(cieloOnly.templateSchemeReader, loaded.templateSchemeReader);

        // Cielo-only host where generic Compose helpers (compositionRecovery + weatherGeometry) still resolve.
        AndroidAutoResolver.Results cieloWithComposeHelpers = cieloOnlyResults(24);
        cieloWithComposeHelpers.diagnostics.remove("compositionRecoveryAbsent");
        cieloWithComposeHelpers.diagnostics.remove("weatherGeometryAbsent");
        cieloWithComposeHelpers.compositionTables = new java.lang.reflect.Field[]{FakeHost.class.getDeclaredField("table")};
        cieloWithComposeHelpers.compositionSlots = FakeHost.class.getDeclaredField("slots");
        cieloWithComposeHelpers.weatherSizeModifier = FakeHost.class.getDeclaredMethod("weatherSizeModifier", Object.class, Object.class);
        cieloWithComposeHelpers.weatherSizeValue = FakeHost.class.getDeclaredField("sizeValue");
        cieloWithComposeHelpers.weatherObserverCallback = FakeHost.class.getDeclaredField("observerCallback");
        cieloWithComposeHelpers.weatherModifierAll = FakeHost.class.getDeclaredMethod("weatherModifierAll", Object.class);
        File helperFile = new File(temp.getRoot(), "cielo-with-helpers.properties");
        assertTrue(AutoSymbolCache.save(helperFile, id, cieloWithComposeHelpers));
        AndroidAutoResolver.Results loadedHelpers = AutoSymbolCache.load(helperFile, id, getClass().getClassLoader());
        assertNotNull(loadedHelpers);
        assertNull(loadedHelpers.weatherRenderer);
        assertEquals(cieloWithComposeHelpers.compositionSlots, loadedHelpers.compositionSlots);
        assertEquals(cieloWithComposeHelpers.weatherSizeModifier, loadedHelpers.weatherSizeModifier);
    }

    @Test public void partialCoolwalkAndOptionalGroupsAreRejected() throws Exception {
        // weatherUnresolved alongside partial or populated weather fields must be rejected.
        AndroidAutoResolver.Results partialWeather = cieloOnlyResults(24);
        partialWeather.weatherRenderer = FakeHost.class.getDeclaredMethod(
                "weatherRenderer", Object.class, Object.class, Object.class, int.class);
        assertFalse(AutoSymbolCache.isCacheable(partialWeather));

        AndroidAutoResolver.Results weatherWithUnresolved = sampleResults(24);
        weatherWithUnresolved.diagnostics.put("weatherUnresolved", "late failure");
        assertFalse(AutoSymbolCache.isCacheable(weatherWithUnresolved));

        // Legacy weather without primary weather renderer must be rejected.
        AndroidAutoResolver.Results orphanLegacyWeather = cieloOnlyResults(24);
        orphanLegacyWeather.diagnostics.remove("weatherAbsent");
        orphanLegacyWeather.legacyWeatherRenderer = FakeHost.class.getDeclaredMethod(
                "weatherRenderer", Object.class, Object.class, Object.class, int.class);
        assertFalse(AutoSymbolCache.isCacheable(orphanLegacyWeather));

        // Partial dashboardCards or dashboardCards without weather must be rejected.
        AndroidAutoResolver.Results partialDashboard = sampleResults(24);
        partialDashboard.dashboardCardsRead = null;
        assertFalse(AutoSymbolCache.isCacheable(partialDashboard));

        AndroidAutoResolver.Results orphanDashboard = cieloOnlyResults(24);
        orphanDashboard.diagnostics.remove("dashboardCardsAbsent");
        orphanDashboard.dashboardLayout = FakeHost.class.getDeclaredMethod("dashboardLayout",
                boolean.class, Object.class, Object.class, boolean.class, Object.class,
                Object.class, Object.class, int.class, int.class);
        orphanDashboard.dashboardCardsRead = FakeHost.class.getDeclaredMethod("dashboardCardsRead", Object.class);
        orphanDashboard.navigationSuggestionCardField = FakeHost.class.getDeclaredField("NAV_CARD");
        orphanDashboard.navigationSuggestionCard = FakeHost.NAV_CARD;
        assertFalse(AutoSymbolCache.isCacheable(orphanDashboard));

        // Weather card presence without dashboardCards must be rejected.
        AndroidAutoResolver.Results orphanWeatherCard = cieloOnlyResults(24);
        orphanWeatherCard.weatherCardField = FakeHost.class.getDeclaredField("WEATHER_CARD");
        orphanWeatherCard.weatherCard = FakeHost.WEATHER_CARD;
        orphanWeatherCard.dashboardCardPayloadField = FakeHost.class.getDeclaredField("payloadCard");
        assertFalse(AutoSymbolCache.isCacheable(orphanWeatherCard));

        // Partial compositionRecovery on Cielo-only must be rejected.
        AndroidAutoResolver.Results partialComp = cieloOnlyResults(24);
        partialComp.diagnostics.remove("compositionRecoveryAbsent");
        partialComp.compositionSlots = FakeHost.class.getDeclaredField("slots");
        assertFalse(AutoSymbolCache.isCacheable(partialComp));

        // Partial weatherGeometry on Cielo-only must be rejected.
        AndroidAutoResolver.Results partialGeom = cieloOnlyResults(24);
        partialGeom.diagnostics.remove("weatherGeometryAbsent");
        partialGeom.weatherSizeModifier = FakeHost.class.getDeclaredMethod("weatherSizeModifier", Object.class, Object.class);
        partialGeom.weatherSizeValue = FakeHost.class.getDeclaredField("sizeValue");
        partialGeom.weatherObserverCallback = FakeHost.class.getDeclaredField("observerCallback");
        assertFalse(AutoSymbolCache.isCacheable(partialGeom));

        // Partial fullBadge (with or without fullBadgeUnresolved) must be rejected.
        AndroidAutoResolver.Results partialBadge = sampleResults(24);
        partialBadge.fullBadgeDrawable = null;
        assertFalse(AutoSymbolCache.isCacheable(partialBadge));
        partialBadge.diagnostics.put("fullBadgeUnresolved", "partial");
        assertFalse(AutoSymbolCache.isCacheable(partialBadge));

        // Core and optional *Unresolved query errors must never persist empty families as warm absence.
        for (String key : new String[]{
                "resolverUnresolved", "mediaUnresolved", "interopUnresolved", "fullTemplateUnresolved",
                "weatherUnresolved", "dashboardCardsUnresolved", "compositionRecoveryUnresolved",
                "weatherGeometryUnresolved", "playerSpaceUnresolved", "mediaBadgesUnresolved",
                "compactBadgeUnresolved", "fullBadgeUnresolved"}) {
            AndroidAutoResolver.Results errored = cieloOnlyResults(24);
            errored.diagnostics.put(key, "java.lang.RuntimeException: transient DexKit query failure");
            assertFalse("Query error " + key + " must block caching even when family is empty",
                    AutoSymbolCache.isCacheable(errored));
            File errFile = new File(temp.getRoot(), "err-" + key + ".properties");
            assertFalse("save() must refuse to persist " + key, AutoSymbolCache.save(errFile, "id", errored));
            assertFalse(errFile.exists());
        }
    }

    @Test public void weatherRecoveryPolicySkipsScanWhenScopeWasCapturedOnWarmStart() {
        // Cold start (no weather scope observed yet): recover immediately once active + Spotify.
        assertTrue(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, false, 1000, 1000));
        // Warm start (weather scope already observed on frame 1): skip recovery during grace window.
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, true, 1000, 1000));
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, true, 1000, 2499));
        // If targeted recomposition succeeded (emissions > 0), never run recovery even after grace window.
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, true, 1, true, 1000, 5000));
        // Defensive fallback: if targeted recomposition never emitted after grace window, allow recovery.
        assertTrue(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, true, 1000, 2500));
        // Inactive or non-Spotify: never run recovery.
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(false, true, 0, false, 1000, 5000));
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, false, 0, false, 1000, 5000));
    }

    @Test public void warmLoadSkipsNativeScanMonitorAndChecksModuleBuild() throws Exception {
        File file = temp.newFile();
        String id = AutoSymbolCache.apkIdentity(file.getPath(), 5, 7);
        String hash = com.eza.spicyex.BuildConfig.MODULE_SOURCE_SHA256;
        assertTrue(hash.matches("[0-9a-f]{64}"));
        assertTrue(id.contains("|module=" + hash));
        assertTrue(AutoSymbolCache.save(file, id, sampleResults(true)));
        ClassLoader loader = getClass().getClassLoader();
        assertNull(AndroidAutoResolver.loadCached(file, id.replace(hash, "different"), loader));
        synchronized (AndroidAutoResolver.class) {
            java.util.concurrent.FutureTask<AndroidAutoResolver.Results> warm =
                    new java.util.concurrent.FutureTask<>(() -> AndroidAutoResolver.loadCached(file, id, loader));
            new Thread(warm).start();
            assertTrue(warm.get(2, java.util.concurrent.TimeUnit.SECONDS).fromCache);
        }
    }
}
