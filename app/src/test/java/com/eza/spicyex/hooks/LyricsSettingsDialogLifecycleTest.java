package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Regression tests for Bug #1: settings dialog teardown must not restart a stopped shell loop. */
public class LyricsSettingsDialogLifecycleTest {
    @Test
    public void dismissImmediatelySuppressesSchedulerResumeAndCallbacks() {
        AtomicBoolean shellRunning = new AtomicBoolean(true);
        AtomicInteger resumed = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        AtomicInteger editorOpened = new AtomicInteger();
        AtomicInteger dialogDismissed = new AtomicInteger();

        LyricsSettingsDialogController controller = new LyricsSettingsDialogController(
                null,
                resumed::incrementAndGet,
                null,
                null,
                closed::incrementAndGet,
                mode -> editorOpened.incrementAndGet(),
                null,
                shellRunning::get,
                "Test");

        boolean[] suppress = controller.beginTestSession(dialogDismissed::incrementAndGet);
        int[] pendingEditor = {1};

        // Shell stops while dialog is open: dismissImmediately cancels resume before onDismiss runs.
        shellRunning.set(false);
        controller.dismissImmediately();
        assertEquals(1, dialogDismissed.get());
        assertTrue(suppress[0]);

        // Even if the platform delivers onDismiss asynchronously after restart, this dialog stays suppressed.
        shellRunning.set(true);
        controller.onDialogDismissed(null, suppress, pendingEditor);

        assertEquals(0, resumed.get());
        assertEquals(0, closed.get());
        assertEquals(0, editorOpened.get());
        assertEquals(0, pendingEditor[0]);
    }

    @Test
    public void dismissAfterShellStoppedRefusesToRestartFrameScheduler() {
        AtomicBoolean shellRunning = new AtomicBoolean(false);
        AtomicInteger resumed = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        AtomicInteger editorOpened = new AtomicInteger();

        LyricsSettingsDialogController controller = new LyricsSettingsDialogController(
                null,
                resumed::incrementAndGet,
                null,
                null,
                closed::incrementAndGet,
                mode -> editorOpened.incrementAndGet(),
                null,
                shellRunning::get,
                "Test");

        boolean[] suppress = controller.beginTestSession(() -> {});
        int[] pendingEditor = {2};
        controller.onDialogDismissed(null, suppress, pendingEditor);

        assertEquals(0, resumed.get());
        assertEquals(0, closed.get());
        assertEquals(0, editorOpened.get());
        assertEquals(0, pendingEditor[0]);
    }

    @Test
    public void normalDismissWhileShellRunningResumesSchedulerAndCallbacks() {
        AtomicBoolean shellRunning = new AtomicBoolean(true);
        AtomicInteger resumed = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        AtomicInteger editorMode = new AtomicInteger();

        LyricsSettingsDialogController controller = new LyricsSettingsDialogController(
                null,
                resumed::incrementAndGet,
                null,
                null,
                closed::incrementAndGet,
                editorMode::set,
                null,
                shellRunning::get,
                "Test");

        boolean[] suppress = controller.beginTestSession(() -> {});
        int[] pendingEditor = {3};
        controller.onDialogDismissed(null, suppress, pendingEditor);

        assertEquals(1, resumed.get());
        assertEquals(1, closed.get());
        assertEquals(3, editorMode.get());
        assertEquals(0, pendingEditor[0]);
    }
}
