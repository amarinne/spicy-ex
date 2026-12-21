package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.ViewTreeObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** Regression tests for Bug #2: PreDrawListener registration must not leak across stop/detach/merge. */
public class NativeSpicyShellPreDrawRegistrationTest {
    private static final class FakeObserver implements NativeSpicyShellView.PreDrawRegistration.ObserverOps {
        boolean alive = true;
        final List<ViewTreeObserver.OnPreDrawListener> listeners = new ArrayList<>();
        int addCalls;
        int removeCalls;

        @Override public boolean isAlive() { return alive; }

        @Override public void add(ViewTreeObserver.OnPreDrawListener listener) {
            addCalls++;
            listeners.add(listener);
        }

        @Override public void remove(ViewTreeObserver.OnPreDrawListener listener) {
            removeCalls++;
            listeners.remove(listener);
        }
    }

    @Test
    public void startReflowStopUnregistersEveryPreDrawListener() {
        FakeObserver windowObserver = new FakeObserver();
        NativeSpicyShellView.PreDrawRegistration scrollReg =
                new NativeSpicyShellView.PreDrawRegistration(() -> windowObserver);
        NativeSpicyShellView.PreDrawRegistration reflowReg =
                new NativeSpicyShellView.PreDrawRegistration(() -> windowObserver);

        ViewTreeObserver.OnPreDrawListener scrollListener = () -> true;
        ViewTreeObserver.OnPreDrawListener reflowListener = () -> true;

        scrollReg.register(scrollListener);
        reflowReg.register(reflowListener);
        assertEquals(2, windowObserver.listeners.size());

        // Re-registering the same listener is a no-op (no duplicate leak).
        scrollReg.register(scrollListener);
        assertEquals(2, windowObserver.addCalls);

        scrollReg.unregister();
        reflowReg.unregister();
        assertTrue(windowObserver.listeners.isEmpty());
        assertEquals(windowObserver.addCalls, windowObserver.removeCalls);
        assertFalse(scrollReg.isRegistered());
        assertFalse(reflowReg.isRegistered());
    }

    @Test
    public void floatingObserverMergeStillUnregistersFromLiveWindowObserver() {
        FakeObserver floating = new FakeObserver();
        FakeObserver windowObserver = new FakeObserver();
        AtomicReference<FakeObserver> current = new AtomicReference<>(floating);

        NativeSpicyShellView.PreDrawRegistration reg =
                new NativeSpicyShellView.PreDrawRegistration(current::get);
        ViewTreeObserver.OnPreDrawListener listener = () -> true;

        // Registered before attach on floating observer.
        reg.register(listener);
        assertEquals(1, floating.listeners.size());

        // Simulate Android merging floating observer into window observer on attach.
        windowObserver.listeners.addAll(floating.listeners);
        floating.listeners.clear();
        floating.alive = false;
        current.set(windowObserver);

        reg.unregister();
        assertTrue(windowObserver.listeners.isEmpty());
        assertEquals(1, windowObserver.removeCalls);
    }

    @Test
    public void refreshAttachedObserverAllowsRemovalEvenAfterViewDetaches() {
        FakeObserver floatingBefore = new FakeObserver();
        FakeObserver windowObserver = new FakeObserver();
        FakeObserver floatingAfter = new FakeObserver();
        AtomicReference<FakeObserver> current = new AtomicReference<>(floatingBefore);

        NativeSpicyShellView.PreDrawRegistration reg =
                new NativeSpicyShellView.PreDrawRegistration(current::get);
        ViewTreeObserver.OnPreDrawListener listener = () -> true;

        reg.register(listener);
        // Attach merges into windowObserver.
        windowObserver.listeners.addAll(floatingBefore.listeners);
        floatingBefore.listeners.clear();
        floatingBefore.alive = false;
        current.set(windowObserver);
        reg.refreshAttachedObserver();

        // Child detaches first so current observer returns a fresh floating observer while window lives.
        current.set(floatingAfter);
        reg.unregister();

        assertTrue("saved live window observer must still drop listener on detach",
                windowObserver.listeners.isEmpty());
        assertEquals(1, windowObserver.removeCalls);
    }

    @Test
    public void deadObserverLeavesRegistrationUnregistered() {
        FakeObserver dead = new FakeObserver();
        dead.alive = false;
        NativeSpicyShellView.PreDrawRegistration reg =
                new NativeSpicyShellView.PreDrawRegistration(() -> dead);

        reg.register(() -> true);
        assertFalse("dead observer must leave registration unregistered", reg.isRegistered());
        assertEquals(0, dead.addCalls);
    }
}
