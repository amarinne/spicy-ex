package com.eza.spicyex.auto;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.PatternMatcher;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Grants Spotify and Android Auto implicit package visibility for the Auto bridge endpoints.
 *
 * <p>Updating either package clears its non-retained URI visibility grant while the module process
 * stays alive. Because Android 8.0+ blocks manifest receivers for implicit package broadcasts, the
 * receiver registers dynamically on the application context and re-grants on package updates.
 */
final class AutoBridgeAccess {
    static final String SPOTIFY_PACKAGE = "com.spotify.music";
    static final String GEARHEAD_PACKAGE = "com.google.android.projection.gearhead";
    static final List<String> TARGET_PACKAGES =
            Collections.unmodifiableList(Arrays.asList(SPOTIFY_PACKAGE, GEARHEAD_PACKAGE));

    private static final ReceiverRegistrar RECEIVER_REGISTRAR = new ReceiverRegistrar();
    private static final PackageReceiver PACKAGE_RECEIVER = new PackageReceiver();

    private AutoBridgeAccess() { }

    static void grant(Context context) {
        grant(context, RECEIVER_REGISTRAR, PACKAGE_RECEIVER, Build.VERSION.SDK_INT);
    }

    static void grant(Context context, ReceiverRegistrar registrar, BroadcastReceiver receiver, int sdkInt) {
        if (context == null) return;
        registerPackageReceiver(context, registrar, receiver, sdkInt);
        grantUriPermissions(context);
    }

    static void grantUriPermissions(Context context) {
        if (context == null) return;
        for (String pkg : TARGET_PACKAGES) {
            try {
                context.grantUriPermission(
                        pkg, AutoPrototypeProvider.URI, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (RuntimeException ignored) {
                // One peer package may be absent; keep granting visibility to the other.
            }
        }
    }

    static boolean registerPackageReceiver(
            Context context, ReceiverRegistrar registrar, BroadcastReceiver receiver, int sdkInt) {
        if (context == null || registrar == null || receiver == null) return false;
        Context appContext = context.getApplicationContext();
        Context target = appContext != null ? appContext : context;
        return registrar.registerIfNeeded(() -> {
            try {
                IntentFilter filter = buildPackageIntentFilter();
                if (sdkInt >= 33) {
                    target.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    target.registerReceiver(receiver, filter);
                }
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        });
    }

    static IntentFilter buildPackageIntentFilter() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        for (String pkg : TARGET_PACKAGES) {
            filter.addDataSchemeSpecificPart(pkg, PatternMatcher.PATTERN_LITERAL);
        }
        return filter;
    }

    static boolean isTargetPackageChange(String action, String packageName) {
        if (!Intent.ACTION_PACKAGE_ADDED.equals(action)
                && !Intent.ACTION_PACKAGE_REPLACED.equals(action)) {
            return false;
        }
        return SPOTIFY_PACKAGE.equals(packageName) || GEARHEAD_PACKAGE.equals(packageName);
    }

    static boolean dispatchPackageChange(String action, String packageName, Runnable onTargetChanged) {
        if (!isTargetPackageChange(action, packageName)) return false;
        onTargetChanged.run();
        return true;
    }

    /** Tracks one-time process-wide registration; failed attempts remain retryable. */
    static final class ReceiverRegistrar {
        private boolean registered;

        synchronized boolean registerIfNeeded(BooleanSupplier register) {
            if (registered) return false;
            boolean succeeded = register.getAsBoolean();
            if (succeeded) registered = true;
            return succeeded;
        }

        synchronized boolean isRegistered() {
            return registered;
        }
    }

    static final class PackageReceiver extends BroadcastReceiver {
        private final ReceiverRegistrar registrar;
        private final int sdkInt;

        PackageReceiver() {
            this(RECEIVER_REGISTRAR, Build.VERSION.SDK_INT);
        }

        PackageReceiver(ReceiverRegistrar registrar, int sdkInt) {
            this.registrar = registrar;
            this.sdkInt = sdkInt;
        }

        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            Uri data = intent == null ? null : intent.getData();
            String packageName = data == null ? null : data.getSchemeSpecificPart();
            dispatchPackageChange(action, packageName,
                    () -> grant(context, registrar, this, sdkInt));
        }
    }
}
