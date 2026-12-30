package com.eza.spicyex.auto;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Tells a car display that only went dark from one that disconnected.
 *
 * <p>Gearhead detaches the projection surface and reuses the same display (always on Android 16
 * teardown), which reads as a display that is off but still present. Its compositions survive, so
 * nothing composes the dock rail again and facts learned from it must survive too.
 */
final class AutoProjectionSession {
    enum Change { NONE, STARTED, DARKENED, RESUMED, REPLACED, ENDED }

    private Set<Integer> displays = new HashSet<>();
    private boolean lit;

    /** @param present every non-default display; @param on those of them that are on */
    Change update(Set<Integer> present, Set<Integer> on) {
        if (!on.isEmpty()) {
            boolean wasLit = lit, known = !displays.isEmpty();
            boolean sameDisplay = !Collections.disjoint(displays, on);
            lit = true;
            displays = new HashSet<>(on);
            if (!known) return Change.STARTED;
            if (!sameDisplay) return Change.REPLACED;
            return wasLit ? Change.NONE : Change.RESUMED;
        }
        if (displays.isEmpty()) return Change.NONE;
        boolean wasLit = lit;
        lit = false;
        displays.retainAll(present);
        if (displays.isEmpty()) return Change.ENDED;
        return wasLit ? Change.DARKENED : Change.NONE;
    }
}
