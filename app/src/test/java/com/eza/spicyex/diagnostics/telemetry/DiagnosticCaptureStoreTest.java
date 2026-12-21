package com.eza.spicyex.diagnostics.telemetry;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Regressions for interrupted captures with a missing description file and non-destructive peek. */
public class DiagnosticCaptureStoreTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static final class MemoryBackend implements DiagnosticCaptureStore.Backend {
        private final File eventFile;
        private final File descriptionFile;
        private final Map<String, Object> prefs = new HashMap<>();
        long wall = 1_700_000_000_000L;
        long elapsed = 10_000L;

        MemoryBackend(File dir) {
            this.eventFile = new File(dir, "spicy-diagnostic-events-v1.jsonl");
            this.descriptionFile = new File(dir, "spicy-diagnostic-description-v1.txt");
        }

        @Override public File eventFile() { return eventFile; }
        @Override public File descriptionFile() { return descriptionFile; }
        @Override public boolean getBoolean(String key, boolean fallback) {
            Object v = prefs.get(key);
            return v instanceof Boolean ? (Boolean) v : fallback;
        }
        @Override public String getString(String key, String fallback) {
            Object v = prefs.get(key);
            return v instanceof String ? (String) v : fallback;
        }
        @Override public long getLong(String key, long fallback) {
            Object v = prefs.get(key);
            return v instanceof Long ? (Long) v : fallback;
        }
        @Override public boolean commitStart(String reportId, String category, long w, long e,
                                             boolean interrupted) {
            prefs.put("active", true);
            prefs.put("report_id", reportId);
            prefs.put("category", category);
            prefs.put("started_wall", w);
            prefs.put("started_elapsed", e);
            prefs.put("interrupted", interrupted);
            prefs.put("truncated", false);
            return true;
        }
        @Override public void markInterrupted() { prefs.put("interrupted", true); }
        @Override public void markTruncated() { prefs.put("truncated", true); }
        @Override public void clearPrefs() { prefs.clear(); }
        @Override public long wallMs() { return wall; }
        @Override public long elapsedMs() { return elapsed; }
        @Override public void scheduleExpiry(long delayMs) {}
        @Override public void cancelExpiry() {}
    }

    @Test
    public void missingDescriptionFileMarksInterruptedWithValidFallbackAndPreservesEventsOnPeek() throws Exception {
        MemoryBackend backend = new MemoryBackend(temp.newFolder());
        String reportId = "R1-00000000000000000000000002";

        DiagnosticCaptureStore.CaptureState started = DiagnosticCaptureStore.start(
                backend, reportId, "timing", "Lyrics lag behind after seeking.");
        assertTrue(started.active);
        assertFalse(started.interrupted);

        backend.wall += 1_000L;
        backend.elapsed += 1_000L;
        DiagnosticCaptureStore.record(backend, "lyrics", "fetch", null,
                Collections.singletonMap("source", "network"));

        // Simulate OS/restart loss of the description file while events remain.
        assertTrue(backend.descriptionFile().delete());

        DiagnosticCaptureStore.CaptureState afterRestart = DiagnosticCaptureStore.state(backend);
        assertTrue(afterRestart.active);
        assertTrue(afterRestart.interrupted);
        assertTrue(DiagnosticReportContract.validDescription(afterRestart.description));
        assertEquals(DiagnosticCaptureStore.INTERRUPTED_MISSING_DESCRIPTION, afterRestart.description);

        // peekFinished returns a valid interrupted capture without wiping stored events.
        DiagnosticCaptureStore.FinishedCapture peeked = DiagnosticCaptureStore.peekFinished(backend);
        assertNotNull(peeked);
        assertTrue(peeked.interrupted);
        assertEquals("interrupted", peeked.outcome);
        assertTrue(DiagnosticReportContract.validDescription(peeked.description));
        assertTrue(peeked.eventsJsonl.contains("\"component\":\"lyrics\""));
        assertTrue("peekFinished must not clear capture before draft save",
                DiagnosticCaptureStore.state(backend).active);

        // finish clears capture and also returns the valid fallback description.
        DiagnosticCaptureStore.FinishedCapture finished = DiagnosticCaptureStore.finish(backend);
        assertNotNull(finished);
        assertTrue(finished.interrupted);
        assertTrue(DiagnosticReportContract.validDescription(finished.description));
        assertTrue(finished.eventsJsonl.contains("\"component\":\"lyrics\""));
        assertFalse(DiagnosticCaptureStore.state(backend).active);
    }
}
