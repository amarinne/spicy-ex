package com.eza.spicyex.auto;

import android.os.Bundle;

/** Lets producer tests hand a real packet to the module's transport validation. */
public final class AutoPrototypeProviderTestAccess {
    private AutoPrototypeProviderTestAccess() { }

    /** Returns the accepted state; throws exactly what the car bridge would throw. */
    public static Bundle publish(Bundle packet) {
        AutoPrototypeProvider.Core core = new AutoPrototypeProvider.Core(on -> { }, () -> { });
        core.setEnabledFromPrefs(true);
        core.call("publish", null, packet, false, true, false);
        return core.call("state", null, null, false, false, true).getBundle("state");
    }
}
