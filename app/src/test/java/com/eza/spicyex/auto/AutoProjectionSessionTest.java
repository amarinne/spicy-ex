package com.eza.spicyex.auto;

import static com.eza.spicyex.auto.AutoProjectionSession.Change.*;
import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class AutoProjectionSessionTest {
    private final AutoProjectionSession session = new AutoProjectionSession();

    @Test public void aDarkDisplayThatReturnsIsTheSameSession() {
        assertEquals(STARTED, session.update(ids(5), ids(5)));
        assertEquals(NONE, session.update(ids(5), ids(5)));
        assertEquals(DARKENED, session.update(ids(5), ids()));
        assertEquals(NONE, session.update(ids(5), ids()));
        assertEquals(RESUMED, session.update(ids(5), ids(5)));
    }

    @Test public void aRemovedDisplayEndsTheSessionEvenAfterItWentDark() {
        session.update(ids(5), ids(5));
        assertEquals(ENDED, session.update(ids(), ids()));
        assertEquals(NONE, session.update(ids(), ids()));
        assertEquals(STARTED, session.update(ids(6), ids(6)));
        assertEquals(DARKENED, session.update(ids(6), ids()));
        assertEquals(ENDED, session.update(ids(), ids()));
        assertEquals(STARTED, session.update(ids(7), ids(7)));
    }

    @Test public void anUnrelatedDisplayNeverKeepsACarSessionAlive() {
        session.update(ids(5, 9), ids(5));
        assertEquals(ENDED, session.update(ids(9), ids()));
        assertEquals(STARTED, session.update(ids(9, 10), ids(10)));
    }

    @Test public void anotherDisplayReplacesTheCarWhetherTheOldOneWasDarkOrLit() {
        session.update(ids(5), ids(5));
        session.update(ids(5), ids());
        assertEquals(REPLACED, session.update(ids(5, 6), ids(6)));
        assertEquals(REPLACED, session.update(ids(7), ids(7)));
        assertEquals(NONE, session.update(ids(7), ids(7)));
    }

    private static Set<Integer> ids(Integer... ids) {
        return ids.length == 0 ? Collections.emptySet() : new HashSet<>(Arrays.asList(ids));
    }
}
