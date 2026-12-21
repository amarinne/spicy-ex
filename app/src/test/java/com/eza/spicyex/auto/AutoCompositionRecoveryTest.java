package com.eza.spicyex.auto;

import org.junit.Test;
import static org.junit.Assert.*;

public class AutoCompositionRecoveryTest {
    static class Scope {
        int calls;
        boolean broken;
        public void invalidate() { calls++; if (broken) throw new IllegalStateException(); }
    }
    static class Table { public Object[] slots; Table(Object... values) { slots = values; } }
    static class Composer { public Table committed, inserting; }

    private AutoCompositionRecovery recovery() throws Exception {
        return new AutoCompositionRecovery(new java.lang.reflect.Field[]{
                Composer.class.getDeclaredField("committed"), Composer.class.getDeclaredField("inserting")},
                Table.class.getDeclaredField("slots"), Scope.class.getDeclaredMethod("invalidate"));
    }

    @Test public void mediaObservationRecoversAnAlreadyComposedWeatherSiblingOnce() throws Exception {
        Scope weather = new Scope(), media = new Scope();
        Composer composer = new Composer();
        composer.committed = new Table("native data", weather, media);
        composer.inserting = new Table(media);
        AutoCompositionRecovery recovery = recovery();
        recovery.remember(composer);
        assertEquals(0, weather.calls); // Nothing invalidates during a composable hook.
        recovery.recover(); recovery.remember(composer); recovery.recover();
        assertEquals(1, weather.calls); assertEquals(1, media.calls);
        assertEquals(1, recovery.compositions); assertEquals(2, recovery.scopes);
        assertEquals(0, recovery.errors);
    }

    @Test public void aBrokenScopeDoesNotPreventOtherScopesOrLoop() throws Exception {
        Scope broken = new Scope(), weather = new Scope(); broken.broken = true;
        Composer composer = new Composer(); composer.committed = new Table(broken, weather);
        AutoCompositionRecovery recovery = recovery(); recovery.remember(composer);
        recovery.recover(); recovery.recover();
        assertEquals(1, broken.calls); assertEquals(1, weather.calls);
        assertEquals(1, recovery.errors);
    }

    @Test public void newlyObservedCompositionHasItsOwnSingleRecoveryAndWorkIsBounded() throws Exception {
        AutoCompositionRecovery recovery = recovery();
        for (int i = 0; i < 20; i++) {
            Composer composer = new Composer(); composer.committed = new Table(new Scope());
            recovery.remember(composer); recovery.recover();
        }
        assertEquals(8, recovery.compositions);
        assertEquals(8, recovery.scopes);
    }

    @Test public void oversizedTableIsReportedWithoutAnUnboundedScan() throws Exception {
        Composer composer = new Composer(); composer.committed = new Table(new Object[32769]);
        AutoCompositionRecovery recovery = recovery(); recovery.remember(composer); recovery.recover();
        assertEquals(1, recovery.errors); assertEquals(0, recovery.scopes);
    }

    @Test public void aNewConnectionGetsOneFreshAttemptForTheSameComposition() throws Exception {
        Scope weather = new Scope();
        Composer composer = new Composer(); composer.committed = new Table(weather);
        AutoCompositionRecovery recovery = recovery(); recovery.remember(composer);
        recovery.recover(); recovery.recover();
        assertEquals(1, weather.calls);
        // The first connection's attempt proves nothing about the next native composition.
        recovery.reset(); recovery.recover(); recovery.recover();
        assertEquals(2, weather.calls);
        assertEquals(2, recovery.compositions);
    }

    @Test public void aScopeThatAppearsAfterTheFirstScanIsRefreshedNextConnection() throws Exception {
        Composer composer = new Composer(); composer.committed = new Table();
        AutoCompositionRecovery recovery = recovery(); recovery.remember(composer);
        recovery.recover();
        Scope weather = new Scope();
        composer.committed = new Table(weather);
        recovery.recover();
        assertEquals(0, weather.calls);
        recovery.reset(); recovery.recover();
        assertEquals(1, weather.calls);
    }

    @Test public void aConnectionResetStaysBoundedAndDoesNotGrowTheComposerSet() throws Exception {
        AutoCompositionRecovery recovery = recovery();
        java.util.List<Composer> retained = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Composer composer = new Composer(); composer.committed = new Table(new Scope());
            retained.add(composer);
            recovery.remember(composer);
        }
        for (int i = 0; i < 5; i++) { recovery.reset(); recovery.recover(); }
        assertEquals(40, recovery.compositions);
        assertEquals(40, recovery.scopes);
        assertFalse(retained.isEmpty());
    }

    @Test public void clearedWeakReferencesDoNotSaturateCapAndRecoveredDoesNotPinComposers() throws Exception {
        AutoCompositionRecovery recovery = recovery();
        java.lang.ref.WeakReference<Composer> firstRef = null;
        for (int i = 0; i < 10; i++) {
            Composer ephemeral = new Composer();
            ephemeral.committed = new Table(new Scope());
            if (i == 0) firstRef = new java.lang.ref.WeakReference<>(ephemeral);
            recovery.remember(ephemeral);
            recovery.recover();
        }
        for (int attempt = 0; attempt < 30 && firstRef.get() != null; attempt++) {
            System.gc();
            Thread.sleep(15L);
        }
        assertNull("recovered set must not strongly pin recovered composers", firstRef.get());

        Scope freshScope = new Scope();
        Composer fresh = new Composer();
        fresh.committed = new Table(freshScope);
        recovery.remember(fresh);
        recovery.recover();
        assertEquals("new composer must be accepted after dead WeakReferences are pruned", 1, freshScope.calls);
    }

    @Test public void concurrentRememberAndRecoverDoNotThrow() throws Exception {
        AutoCompositionRecovery recovery = recovery();
        java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                for (int i = 0; i < 5000 && failure.get() == null; i++) {
                    Composer c = new Composer();
                    c.committed = new Table(new Scope());
                    recovery.remember(c);
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                running.set(false);
            }
        });
        writer.start();
        try {
            while (running.get() && failure.get() == null) {
                recovery.recover();
                recovery.reset();
            }
        } catch (Throwable t) {
            failure.compareAndSet(null, t);
        } finally {
            writer.join(5000);
        }
        assertNull(failure.get());
    }
}
