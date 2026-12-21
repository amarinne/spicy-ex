package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Test;

/** Regression tests for Bug #4: layout editor stop/close teardown & pending callback suppression. */
public class LyricsLayoutEditLifecycleTest {
    @After
    public void tearDown() {
        LyricsLayoutEditorReopenPolicy.clear();
    }

    @Test
    public void teardownRunsTrackedCleanupsOnceAndSuppressesLateCallbacks() {
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();
        AtomicInteger cleanupRuns = new AtomicInteger();
        AtomicInteger lateCleanupRuns = new AtomicInteger();

        assertTrue(lifecycle.isActive(true));
        assertFalse(lifecycle.isActive(false));

        Runnable cleanup1 = cleanupRuns::incrementAndGet;
        Runnable cleanup2 = cleanupRuns::incrementAndGet;
        lifecycle.trackCleanup(cleanup1);
        lifecycle.trackCleanup(cleanup2);

        assertTrue(lifecycle.beginTeardown());
        assertTrue(lifecycle.isClosed());
        assertFalse(lifecycle.isActive(true));
        assertEquals(2, cleanupRuns.get());

        // Idempotent: a second teardown (e.g., onViewDetachedFromWindow after detachForStop) is a no-op.
        assertFalse(lifecycle.beginTeardown());
        assertEquals(2, cleanupRuns.get());

        // Tracking a cleanup after close executes it immediately instead of leaking it.
        lifecycle.trackCleanup(lateCleanupRuns::incrementAndGet);
        assertEquals(1, lateCleanupRuns.get());
    }

    @Test
    public void untrackedCleanupDoesNotRunOnTeardown() {
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();
        AtomicInteger cleanupRuns = new AtomicInteger();
        Runnable completed = cleanupRuns::incrementAndGet;

        lifecycle.trackCleanup(completed);
        lifecycle.untrackCleanup(completed);

        assertTrue(lifecycle.beginTeardown());
        assertEquals(0, cleanupRuns.get());
    }

    @Test
    public void detachLifecyclePreservesRecordedReopenPolicy() {
        LyricsLayoutEditorReopenPolicy.record(true, "card", 1000L);
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();

        assertTrue(lifecycle.beginTeardown());
        assertTrue("stop-time teardown must keep reopen policy intact for rotation",
                LyricsLayoutEditorReopenPolicy.hasPending());
    }

    @Test
    public void windowDetachBeforeStopLeavesOverlayAttachedUntilStopRecordsReopenPolicy() {
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();
        AtomicInteger cleanupRuns = new AtomicInteger();
        AtomicInteger resourceTeardowns = new AtomicInteger();
        AtomicInteger parentRemovals = new AtomicInteger();
        boolean[] overlayInParent = {true};
        lifecycle.trackCleanup(cleanupRuns::incrementAndGet);

        // 1. Window detaches before NativeSpicyShellView.stop() runs (e.g. Activity recreate).
        lifecycle.onWindowDetached(resourceTeardowns::incrementAndGet);
        assertTrue(lifecycle.isClosed());
        assertEquals(1, cleanupRuns.get());
        assertEquals(1, resourceTeardowns.get());
        assertTrue("onViewDetachedFromWindow must not remove overlay during ViewGroup detach",
                overlayInParent[0]);
        assertEquals(0, parentRemovals.get());

        // 2. NativeSpicyShellView.stop() inspects parent attachment and records reopen policy.
        if (overlayInParent[0]) {
            LyricsLayoutEditorReopenPolicy.record(true, "card", 2000L);
        }
        assertTrue("stop() must still see the overlay in parent and record reopen policy",
                LyricsLayoutEditorReopenPolicy.hasPending());

        // 3. stop() invokes detachForStop(), which removes the overlay without double-running teardown.
        lifecycle.detachForStop(resourceTeardowns::incrementAndGet, () -> {
            if (overlayInParent[0]) {
                overlayInParent[0] = false;
                parentRemovals.incrementAndGet();
            }
        });
        assertFalse(overlayInParent[0]);
        assertEquals(1, cleanupRuns.get());
        assertEquals(1, resourceTeardowns.get());
        assertEquals(1, parentRemovals.get());
        assertTrue(LyricsLayoutEditorReopenPolicy.hasPending());
    }

    @Test
    public void stopBeforeWindowDetachRemovesOverlayOnceAndIgnoresSubsequentDetach() {
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();
        AtomicInteger resourceTeardowns = new AtomicInteger();
        AtomicInteger parentRemovals = new AtomicInteger();
        boolean[] overlayInParent = {true};

        lifecycle.detachForStop(resourceTeardowns::incrementAndGet, () -> {
            if (overlayInParent[0]) {
                overlayInParent[0] = false;
                parentRemovals.incrementAndGet();
            }
        });
        assertFalse(overlayInParent[0]);
        assertEquals(1, resourceTeardowns.get());
        assertEquals(1, parentRemovals.get());

        // A late window-detach event after stop() is a clean no-op.
        lifecycle.onWindowDetached(resourceTeardowns::incrementAndGet);
        assertEquals(1, resourceTeardowns.get());
        assertEquals(1, parentRemovals.get());
    }

    @Test
    public void explicitCloseRunsResourcesRemovalAndHostNotificationOnce() {
        LyricsLayoutEditController.SessionLifecycle lifecycle =
                new LyricsLayoutEditController.SessionLifecycle();
        AtomicInteger resources = new AtomicInteger();
        AtomicInteger removals = new AtomicInteger();
        AtomicInteger hostNotifies = new AtomicInteger();

        lifecycle.close(
                resources::incrementAndGet,
                removals::incrementAndGet,
                hostNotifies::incrementAndGet);
        lifecycle.close(
                resources::incrementAndGet,
                removals::incrementAndGet,
                hostNotifies::incrementAndGet);

        assertEquals(1, resources.get());
        assertEquals(1, removals.get());
        assertEquals(1, hostNotifies.get());
    }
}
