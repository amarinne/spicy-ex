package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.eza.spicyex.xposed.platform.ResolvedSymbolCache;
import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Deferred hook installs when a missing class ships in the APK, even if not loadable yet. */
public class NativeLyricsDeferredPresenceTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    @Test
    public void emptyMissingInstallsNothing() {
        AtomicInteger probes = new AtomicInteger();

        boolean install = callAnyMissing(Collections.emptyList(), name -> {
            probes.incrementAndGet();
            return true;
        });

        assertFalse(install);
        assertTrue(probes.get() == 0);
    }

    @Test
    public void skipsOnlyWhenNoMissingShips() {
        boolean install = callAnyMissing(
                Arrays.asList("com.spotify.lyrics.a.Lyrics", "com.spotify.lyrics.a.ColorLyrics"),
                name -> false);

        assertFalse(install);
    }

    @Test
    public void presentButNotLoadableStillInstalls() {
        // Presence is a DexKit name match, never a class load: the probe returns true without
        // calling Class.forName, modelling a class that ships but is not loadable yet.
        boolean install = callAnyMissing(
                Collections.singletonList("com.spotify.lyrics.serviceretrofit.proto.v3.LyricsV3Response"),
                name -> true);

        assertTrue(install);
    }

    @Test
    public void anyShippedNameInstalls() {
        AtomicInteger probes = new AtomicInteger();
        boolean install = callAnyMissing(
                Arrays.asList("com.spotify.lyrics.missing.One", "com.spotify.lyrics.missing.Two"),
                name -> {
                    probes.incrementAndGet();
                    return name.endsWith("Two");
                });

        assertTrue(install);
        assertTrue(probes.get() == 2);
    }

    @Test
    public void dexKitErrorPropagatesForFailSafeInstall() {
        try {
            callAnyMissing(
                    Collections.singletonList("com.spotify.lyrics.missing.One"),
                    name -> {
                        throw new IllegalStateException("DexKit unavailable");
                    });
            fail("probe failure must propagate so the caller fails safe to installing the hook");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().contains("DexKit"));
        }
    }

    @Test
    public void cachedPresenceSkipsDexKitOnWarmRepeatAndReprobesOnApkChange() {
        File file = new File(temporary.getRoot(), "symbols.properties");
        List<String> missing = Arrays.asList(
                "com.spotify.lyrics.data.model.Lyrics",
                "com.spotify.lyrics.offlineimpl.database.LyricsDatabaseEntity");
        AtomicInteger coldProbes = new AtomicInteger();

        ResolvedSymbolCache cold = new ResolvedSymbolCache(file, "resolver=3|spotify|92200",
                getClass().getClassLoader());
        assertFalse(NativeLyricsCaptureHook.missingClassesShipInApk(cold, missing, name -> {
            coldProbes.incrementAndGet();
            return false;
        }));
        assertEquals(2, coldProbes.get());
        assertEquals("hits=0 misses=1", cold.stats());

        // Warm startup with same APK identity and same missing set (even in different order): zero DexKit.
        List<String> reordered = Arrays.asList(missing.get(1), missing.get(0));
        ResolvedSymbolCache warm = new ResolvedSymbolCache(file, "resolver=3|spotify|92200",
                getClass().getClassLoader());
        assertFalse(NativeLyricsCaptureHook.missingClassesShipInApk(warm, reordered, name -> {
            throw new AssertionError("warm launch must not invoke DexKit");
        }));
        assertEquals("hits=1 misses=0", warm.stats());

        // Different missing set uses a distinct key and probes.
        AtomicInteger subsetProbes = new AtomicInteger();
        assertTrue(NativeLyricsCaptureHook.missingClassesShipInApk(
                warm, Collections.singletonList("com.spotify.lyrics.new.Model"), name -> {
                    subsetProbes.incrementAndGet();
                    return true;
                }));
        assertEquals(1, subsetProbes.get());

        // Upgraded APK version invalidates cached false and probes fresh.
        ResolvedSymbolCache upgraded = new ResolvedSymbolCache(file, "resolver=3|spotify|92300",
                getClass().getClassLoader());
        AtomicInteger upgradedProbes = new AtomicInteger();
        assertFalse(NativeLyricsCaptureHook.missingClassesShipInApk(upgraded, missing, name -> {
            upgradedProbes.incrementAndGet();
            return false;
        }));
        assertEquals(2, upgradedProbes.get());
    }

    @Test
    public void failedPresenceProbeIsNotCachedAndFailsSafeToInstall() {
        File file = new File(temporary.getRoot(), "symbols.properties");
        List<String> missing = Collections.singletonList("com.spotify.lyrics.data.model.Lyrics");

        ResolvedSymbolCache cold = new ResolvedSymbolCache(file, "resolver=3|spotify|92200",
                getClass().getClassLoader());
        assertTrue(NativeLyricsCaptureHook.missingClassesShipInApk(cold, missing, name -> {
            throw new IllegalStateException("DexKit unavailable");
        }));

        ResolvedSymbolCache retry = new ResolvedSymbolCache(file, "resolver=3|spotify|92200",
                getClass().getClassLoader());
        AtomicInteger probes = new AtomicInteger();
        assertFalse(NativeLyricsCaptureHook.missingClassesShipInApk(retry, missing, name -> {
            probes.incrementAndGet();
            return false;
        }));
        assertEquals(1, probes.get());
    }

    private static boolean callAnyMissing(java.util.List<String> missing,
            NativeLyricsCaptureHook.DeferredPresenceProbe probe) {
        try {
            return NativeLyricsCaptureHook.anyMissingShipsInApk(missing, probe);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
