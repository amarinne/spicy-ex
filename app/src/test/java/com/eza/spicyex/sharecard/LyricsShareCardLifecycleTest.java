package com.eza.spicyex.sharecard;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Regressions for PullSheet VelocityTracker recycling and stale background snapshot races. */
public class LyricsShareCardLifecycleTest {

    @Test
    public void velocitySlotRecyclesActiveTrackerOnceOnUpCancelOrDetach() {
        List<String> created = new ArrayList<>();
        List<String> recycled = new ArrayList<>();
        LyricsShareCardController.VelocitySlot<String> slot = new LyricsShareCardController.VelocitySlot<>(
                () -> {
                    String id = "vt-" + (created.size() + 1);
                    created.add(id);
                    return id;
                },
                recycled::add);

        String first = slot.obtain();
        assertSame(first, slot.obtain());
        assertSame(first, slot.peek());

        // Detach or ACTION_UP/ACTION_CANCEL recycles once; repeated recycle is idempotent.
        slot.recycle();
        slot.recycle();
        assertNull(slot.peek());
        assertEquals(List.of("vt-1"), recycled);

        // Next touch obtains a fresh tracker.
        String second = slot.obtain();
        assertNotSame(first, second);
        slot.recycle();
        assertEquals(List.of("vt-1", "vt-2"), recycled);
    }

    @Test
    public void snapshotSessionGateRejectsDelayedFrameFromDismissedOrPreviousSheet() {
        Object sheet1 = new Object();
        Object sheet2 = new Object();

        // Sheet 1 active.
        assertTrue(LyricsShareCardController.SnapshotSessionGate.accepts(sheet1, sheet1, 1, 1));
        // Sheet 1 dismissed.
        assertFalse(LyricsShareCardController.SnapshotSessionGate.accepts(null, sheet1, 2, 1));
        // Sheet 2 opened while Sheet 1 snapshot was still in flight.
        assertFalse(LyricsShareCardController.SnapshotSessionGate.accepts(sheet2, sheet1, 3, 1));
        // Sheet 2's own snapshot is accepted.
        assertTrue(LyricsShareCardController.SnapshotSessionGate.accepts(sheet2, sheet2, 3, 3));
    }
}
