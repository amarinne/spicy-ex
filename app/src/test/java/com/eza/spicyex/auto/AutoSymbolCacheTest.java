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
        public static final Object TEXT_ALIGN = new Object();
        public static final Object HORIZ_ALIGN = new Object();
        public static final Object NO_OP = new Object();
        public static final Object EMPTY_MOD = new Object();
        public Object[] slots;
        public Object table;
        public long sizeValue;
        public Object observerCallback;
        public Object mediaIdentity;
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
        public static void mediaTextContainer(Object a) {}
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
        public void metadataApply() {}
        public void mediaPlaybackUpdate() {}
        public void mediaIdentityWriter() {}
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
    }

    private AndroidAutoResolver.Results sampleResults(boolean gearhead181) throws Exception {
        AndroidAutoResolver.Results r = new AndroidAutoResolver.Results();
        r.weatherRenderer = FakeHost.class.getDeclaredMethod("weatherRenderer", Object.class, Object.class, Object.class, int.class);
        r.weatherCallers = new java.lang.reflect.Method[]{
                FakeHost.class.getDeclaredMethod("weatherCaller", Object.class, Object.class, int.class)};
        r.weatherViewModel = FakeWeatherVm.class;
        r.weatherViewModelConstructor = FakeWeatherVm.class.getDeclaredConstructor();
        r.weatherCandidateFields = FakeWeatherVm.class.getDeclaredFields();
        r.dashboardDispatcher = FakeHost.class.getDeclaredMethod("weatherCaller", Object.class, Object.class, int.class);
        r.dashboardLayout = FakeHost.class.getDeclaredMethod("dashboardLayout",
                boolean.class, Object.class, Object.class, boolean.class, Object.class, Object.class, Object.class, int.class, int.class);
        r.dashboardCardsRead = FakeHost.class.getDeclaredMethod("dashboardCardsRead", Object.class);
        r.navigationSuggestionCardField = FakeHost.class.getDeclaredField("NAV_CARD");
        r.navigationSuggestionCard = FakeHost.NAV_CARD;
        r.mediaComposeEntry = FakeHost.class.getDeclaredMethod("mediaComposeEntry", Object.class);
        r.mediaArtwork = FakeHost.class.getDeclaredMethod("mediaArtwork", Object.class);
        r.mediaArtworkContent = FakeHost.class.getDeclaredMethod("mediaArtworkContent", Object.class, Object.class, Object.class);
        r.mediaArtworkModifier = FakeHost.class.getDeclaredMethod("mediaArtworkModifier", Object.class, Object.class);
        r.graphicsLayer = gearhead181
                ? FakeHost.class.getDeclaredMethod("graphicsLayer9",
                        Object.class, float.class, float.class, float.class, float.class, Object.class, boolean.class, int.class, int.class)
                : FakeHost.class.getDeclaredMethod("graphicsLayer10",
                        Object.class, float.class, float.class, float.class, float.class, float.class, Object.class, boolean.class, int.class, int.class);
        r.floatStateConstructor = FakeFloatState.class.getDeclaredConstructor(float.class);
        r.floatStateRead = FakeFloatState.class.getDeclaredMethod("read");
        r.floatStateWrite = FakeFloatState.class.getDeclaredMethod("write", float.class);
        r.mediaContentSlot = gearhead181
                ? FakeHost.class.getDeclaredMethod("slot22",
                        Object.class, Object.class, Object.class, Object.class, long.class, float.class,
                        boolean.class, boolean.class, boolean.class, boolean.class, Object.class, Object.class,
                        Object.class, float.class, boolean.class, boolean.class, Object.class, Object.class,
                        Object.class, int.class, int.class, int.class)
                : FakeHost.class.getDeclaredMethod("slot21",
                        Object.class, Object.class, Object.class, Object.class, long.class, float.class,
                        boolean.class, boolean.class, boolean.class, boolean.class, Object.class, Object.class,
                        Object.class, float.class, boolean.class, boolean.class, Object.class, Object.class,
                        int.class, int.class, int.class);
        r.mediaTextContainer = FakeHost.class.getDeclaredMethod("mediaTextContainer", Object.class);
        r.mediaTextAlignmentField = FakeHost.class.getDeclaredField("TEXT_ALIGN");
        r.mediaTextAlignment = FakeHost.TEXT_ALIGN;
        if (gearhead181) {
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
        r.metadataApply = FakeHost.class.getDeclaredMethod("metadataApply");
        r.mediaPlaybackUpdate = FakeHost.class.getDeclaredMethod("mediaPlaybackUpdate");
        r.mediaIdentityWriter = FakeHost.class.getDeclaredMethod("mediaIdentityWriter");
        r.mediaIdentity = FakeHost.class.getDeclaredField("mediaIdentity");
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
        // Informational diagnostics must not block caching.
        r.diagnostics.put("legacyWeatherUnresolved", "No unique model-owned legacy entry");
        r.diagnostics.put("temperatureUnresolved", "Observable field semantics require runtime validation");
        r.diagnostics.put("expandedActivationUnresolved", "Legacy native component not verified on current template");
        return r;
    }

    @Test public void roundTripPreservesAllSymbolsForGearhead181AndPre181() throws Exception {
        for (boolean is181 : new boolean[]{false, true}) {
            File file = new File(temp.getRoot(), "cache-" + is181 + ".properties");
            String id = "resolver=1|gearhead|" + (is181 ? "181" : "180");
            AndroidAutoResolver.Results original = sampleResults(is181);
            assertTrue(AutoSymbolCache.save(file, id, original));

            AndroidAutoResolver.Results loaded = AutoSymbolCache.load(file, id, getClass().getClassLoader());
            assertNotNull(loaded);
            assertTrue(loaded.fromCache);
            assertEquals("hit", loaded.diagnostics.get("symbolCache"));
            assertEquals(original.weatherRenderer, loaded.weatherRenderer);
            assertArrayEquals(original.weatherCallers, loaded.weatherCallers);
            assertEquals(original.weatherViewModel, loaded.weatherViewModel);
            assertEquals(original.weatherViewModelConstructor, loaded.weatherViewModelConstructor);
            assertEquals(1, loaded.weatherCandidateFields.length);
            assertSame(FakeHost.NAV_CARD, loaded.navigationSuggestionCard);
            assertEquals(original.mediaContentSlot, loaded.mediaContentSlot);
            assertEquals(original.graphicsLayer, loaded.graphicsLayer);
            assertSame(FakeHost.TEXT_ALIGN, loaded.mediaTextAlignment);
            if (is181) assertSame(FakeHost.HORIZ_ALIGN, loaded.mediaHorizontalAlignment);
            else assertNull(loaded.mediaHorizontalAlignment);
            assertTrue(loaded.zeroMediaPadding instanceof FakePadding);
            assertSame(FakeHost.NO_OP, loaded.androidViewNoOp);
            assertSame(FakeHost.EMPTY_MOD, loaded.emptyModifier);
            assertEquals(original.currentScope, loaded.currentScope);
            assertEquals(original.mediaBadgeContent, loaded.mediaBadgeContent);
            assertEquals(FakeHost.class, loaded.mediaBadgeTextScope);
            assertEquals(original.fullBadgePainter, loaded.fullBadgePainter);
            assertEquals(original.fullBadgeIcon, loaded.fullBadgeIcon);
        }
    }

    @Test public void identityChangeMissesCache() throws Exception {
        File file = new File(temp.getRoot(), "version-bump.properties");
        assertTrue(AutoSymbolCache.save(file, "resolver=1|gearhead|181", sampleResults(true)));
        assertNull(AutoSymbolCache.load(file, "resolver=1|gearhead|182", getClass().getClassLoader()));
        assertTrue("Identity mismatch should leave file until replaced by fresh scan", file.exists());
    }

    @Test public void resolverRevisionInvalidatesStaleCacheEntries() throws Exception {
        assertEquals(3, AutoSymbolCache.RESOLVER_REVISION);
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
