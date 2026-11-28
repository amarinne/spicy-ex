package com.eza.spicyex.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class AutoBridgeAccessTest {
    @Test public void targetPackageMatcherAcceptsSpotifyAndGearheadAddsAndReplaces() {
        assertTrue(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_ADDED, AutoBridgeAccess.SPOTIFY_PACKAGE));
        assertTrue(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_REPLACED, AutoBridgeAccess.SPOTIFY_PACKAGE));
        assertTrue(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_ADDED, AutoBridgeAccess.GEARHEAD_PACKAGE));
        assertTrue(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_REPLACED, AutoBridgeAccess.GEARHEAD_PACKAGE));
    }

    @Test public void targetPackageMatcherIgnoresUnrelatedPackagesAndActions() {
        assertFalse(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_ADDED, "com.example.other"));
        assertFalse(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_REPLACED, "com.spotify.lite"));
        assertFalse(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_REMOVED, AutoBridgeAccess.SPOTIFY_PACKAGE));
        assertFalse(AutoBridgeAccess.isTargetPackageChange(
                Intent.ACTION_PACKAGE_REMOVED, AutoBridgeAccess.GEARHEAD_PACKAGE));
        assertFalse(AutoBridgeAccess.isTargetPackageChange(null, AutoBridgeAccess.SPOTIFY_PACKAGE));
        assertFalse(AutoBridgeAccess.isTargetPackageChange(Intent.ACTION_PACKAGE_ADDED, null));
    }

    @Test public void grantRegistersReceiverOnceWithApi33NotExportedFlagAndGrantsBothPeers() {
        FakeAndroidContext context = new FakeAndroidContext();
        AutoBridgeAccess.ReceiverRegistrar registrar = new AutoBridgeAccess.ReceiverRegistrar();
        AutoBridgeAccess.PackageReceiver receiver = new AutoBridgeAccess.PackageReceiver(registrar, 34);

        AutoBridgeAccess.grant(context, registrar, receiver, 34);
        AutoBridgeAccess.grant(context, registrar, receiver, 34);

        assertEquals(1, context.receivers.size());
        assertEquals(1, context.receiverFilters.size());
        IntentFilter filter = context.receiverFilters.get(0);
        assertEquals(Arrays.asList(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED),
                filter.actions);
        assertEquals("package", filter.scheme);
        assertEquals(Arrays.asList(AutoBridgeAccess.SPOTIFY_PACKAGE, AutoBridgeAccess.GEARHEAD_PACKAGE),
                filter.schemeSpecificParts);
        assertEquals(Integer.valueOf(Context.RECEIVER_NOT_EXPORTED), context.receiverFlags.get(0));
        assertEquals(4, context.grantedUriPermissions.size());
        String expectedSpotify = AutoBridgeAccess.SPOTIFY_PACKAGE + "|"
                + AutoPrototypeProvider.URI + "|" + Intent.FLAG_GRANT_READ_URI_PERMISSION;
        String expectedGearhead = AutoBridgeAccess.GEARHEAD_PACKAGE + "|"
                + AutoPrototypeProvider.URI + "|" + Intent.FLAG_GRANT_READ_URI_PERMISSION;
        assertEquals(Arrays.asList(expectedSpotify, expectedGearhead, expectedSpotify, expectedGearhead),
                context.grantedUriPermissions);
    }

    @Test public void preApi33RegistersWithoutExportFlagsAndRetriesAfterFailure() {
        FakeAndroidContext context = new FakeAndroidContext();
        AutoBridgeAccess.ReceiverRegistrar registrar = new AutoBridgeAccess.ReceiverRegistrar();
        AutoBridgeAccess.PackageReceiver receiver = new AutoBridgeAccess.PackageReceiver(registrar, 32);

        context.receiverRegistrationError = new SecurityException("transient");
        AutoBridgeAccess.grant(context, registrar, receiver, 32);
        assertFalse(registrar.isRegistered());
        assertEquals(0, context.receivers.size());
        assertEquals(2, context.grantedUriPermissions.size());

        context.receiverRegistrationError = null;
        AutoBridgeAccess.grant(context, registrar, receiver, 32);
        assertTrue(registrar.isRegistered());
        assertEquals(1, context.receivers.size());
        assertEquals(Integer.valueOf(-1), context.receiverFlags.get(0));
    }

    @Test public void missingPeerGrantFailureDoesNotBlockOtherPeer() {
        FakeAndroidContext context = new FakeAndroidContext();
        context.failingGrantPackages.add(AutoBridgeAccess.GEARHEAD_PACKAGE);

        AutoBridgeAccess.grantUriPermissions(context);

        assertEquals(1, context.grantedUriPermissions.size());
        assertTrue(context.grantedUriPermissions.get(0).startsWith(AutoBridgeAccess.SPOTIFY_PACKAGE + "|"));
    }

    @Test public void packageReceiverReGrantsOnlyOnSpotifyOrGearheadUpdates() {
        FakeAndroidContext context = new FakeAndroidContext();
        AutoBridgeAccess.ReceiverRegistrar registrar = new AutoBridgeAccess.ReceiverRegistrar();
        AutoBridgeAccess.PackageReceiver receiver = new AutoBridgeAccess.PackageReceiver(registrar, 34);
        AutoBridgeAccess.grant(context, registrar, receiver, 34);
        context.grantedUriPermissions.clear();

        receiver.onReceive(context, new Intent(Intent.ACTION_PACKAGE_REPLACED,
                Uri.parse("package:" + AutoBridgeAccess.SPOTIFY_PACKAGE)));
        assertEquals(2, context.grantedUriPermissions.size());

        context.grantedUriPermissions.clear();
        receiver.onReceive(context, new Intent(Intent.ACTION_PACKAGE_ADDED,
                Uri.parse("package:" + AutoBridgeAccess.GEARHEAD_PACKAGE)));
        assertEquals(2, context.grantedUriPermissions.size());

        context.grantedUriPermissions.clear();
        receiver.onReceive(context, new Intent(Intent.ACTION_PACKAGE_REPLACED,
                Uri.parse("package:com.example.unrelated")));
        receiver.onReceive(context, new Intent(Intent.ACTION_PACKAGE_REMOVED,
                Uri.parse("package:" + AutoBridgeAccess.SPOTIFY_PACKAGE)));
        receiver.onReceive(context, null);
        assertTrue(context.grantedUriPermissions.isEmpty());
        assertEquals(1, context.receivers.size());
    }

    @Test public void receiverRegistrarRegistersOnceAndRetriesAfterFailure() {
        AutoBridgeAccess.ReceiverRegistrar registrar = new AutoBridgeAccess.ReceiverRegistrar();
        AtomicInteger attempts = new AtomicInteger();

        assertFalse(registrar.registerIfNeeded(() -> {
            attempts.incrementAndGet();
            return false;
        }));
        assertFalse(registrar.isRegistered());

        assertTrue(registrar.registerIfNeeded(() -> {
            attempts.incrementAndGet();
            return true;
        }));
        assertTrue(registrar.isRegistered());

        assertFalse(registrar.registerIfNeeded(() -> {
            attempts.incrementAndGet();
            return true;
        }));
        assertEquals(2, attempts.get());
    }

    @Test public void dispatchPackageChangeInvokesCallbackOnlyForTargetUpdates() {
        List<String> hits = new ArrayList<>();
        assertTrue(AutoBridgeAccess.dispatchPackageChange(
                Intent.ACTION_PACKAGE_REPLACED, AutoBridgeAccess.SPOTIFY_PACKAGE, () -> hits.add("spotify")));
        assertTrue(AutoBridgeAccess.dispatchPackageChange(
                Intent.ACTION_PACKAGE_ADDED, AutoBridgeAccess.GEARHEAD_PACKAGE, () -> hits.add("gearhead")));
        assertFalse(AutoBridgeAccess.dispatchPackageChange(
                Intent.ACTION_PACKAGE_REPLACED, "com.example.other", () -> hits.add("other")));
        assertEquals(Arrays.asList("spotify", "gearhead"), hits);
    }
}
