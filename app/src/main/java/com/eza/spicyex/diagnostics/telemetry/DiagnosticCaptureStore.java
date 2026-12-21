package com.eza.spicyex.diagnostics.telemetry;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Spotify-cache capture state. It never reads logcat, LSPosed files, or arbitrary paths. */
public final class DiagnosticCaptureStore {
    public static final long TTL_MS = 30L * 60L * 1000L;
    public static final String INTERRUPTED_MISSING_DESCRIPTION =
            "Capture interrupted after restart (description missing)";
    private static final long DEDUPE_MS = 5_000L;
    private static final String PREFS = "spicy_diagnostic_capture_v1";
    private static final String FILE_NAME = "spicy-diagnostic-events-v1.jsonl";
    private static final String DESCRIPTION_FILE_NAME = "spicy-diagnostic-description-v1.txt";
    private static final Object LOCK = new Object();
    private static final Map<String, Long> LAST_EVENT_AT = new ConcurrentHashMap<>();
    private static Handler main;
    private static Runnable expiryTask;

    /** Storage/clock seam so interrupted-capture flows are JVM-testable on real files. */
    interface Backend {
        File eventFile();
        File descriptionFile();
        boolean getBoolean(String key, boolean fallback);
        String getString(String key, String fallback);
        long getLong(String key, long fallback);
        boolean commitStart(String reportId, String category, long wall, long elapsed,
                            boolean interrupted);
        void markInterrupted();
        void markTruncated();
        void clearPrefs();
        long wallMs();
        long elapsedMs();
        void scheduleExpiry(long delayMs);
        void cancelExpiry();
    }

    private DiagnosticCaptureStore() {
    }

    public static CaptureState start(Context context, String reportId, String category,
                                     String description) {
        return start(androidBackend(context), reportId, category, description);
    }

    static CaptureState start(Backend backend, String reportId, String category,
                              String description) {
        synchronized (LOCK) {
            if (!DiagnosticReportContract.validReportId(reportId)
                    || !DiagnosticReportContract.validCategory(category)
                    || !DiagnosticReportContract.validDescription(description)) {
                return CaptureState.inactive();
            }
            clearLocked(backend);
            File file = backend.eventFile();
            boolean created = write(file, "");
            boolean descriptionCreated = writeDescription(backend.descriptionFile(), description);
            long wall = backend.wallMs();
            long elapsed = backend.elapsedMs();
            boolean committed = backend.commitStart(
                    reportId, category, wall, elapsed, !created || !descriptionCreated);
            if (!committed) {
                clearLocked(backend);
                return CaptureState.inactive();
            }
            backend.scheduleExpiry(TTL_MS);
            return readLocked(backend, true);
        }
    }

    public static CaptureState state(Context context) {
        return state(androidBackend(context));
    }

    static CaptureState state(Backend backend) {
        synchronized (LOCK) {
            return readLocked(backend, true);
        }
    }

    /**
     * Snapshots the active capture for report assembly without clearing stored events, so a
     * preparation or draft-save failure never discards captured data.
     */
    public static FinishedCapture peekFinished(Context context) {
        return peekFinished(androidBackend(context));
    }

    static FinishedCapture peekFinished(Backend backend) {
        synchronized (LOCK) {
            return finishLocked(backend, false);
        }
    }

    public static FinishedCapture finish(Context context) {
        return finish(androidBackend(context));
    }

    static FinishedCapture finish(Backend backend) {
        synchronized (LOCK) {
            return finishLocked(backend, true);
        }
    }

    private static FinishedCapture finishLocked(Backend backend, boolean clearAfter) {
        CaptureState state = readLocked(backend, true);
        if (!state.active) return null;
        String events = readBounded(backend.eventFile());
        boolean interrupted = state.interrupted;
        if (events == null) {
            events = "";
            interrupted = true;
        }
        String description = DiagnosticReportContract.validDescription(state.description)
                ? state.description
                : INTERRUPTED_MISSING_DESCRIPTION;
        if (!DiagnosticReportContract.validDescription(state.description)) {
            interrupted = true;
        }
        FinishedCapture result = new FinishedCapture(
                state.reportId,
                state.category,
                description,
                state.startedAtWallMs,
                backend.wallMs(),
                interrupted ? "interrupted" : "captured",
                interrupted,
                state.truncated,
                events
        );
        if (clearAfter) clearLocked(backend);
        return result;
    }

    public static void cancel(Context context) {
        cancel(androidBackend(context));
    }

    static void cancel(Backend backend) {
        synchronized (LOCK) {
            clearLocked(backend);
        }
    }

    public static void record(Context context, String component, String operation, Throwable error,
                              Map<String, String> safeContext) {
        record(androidBackend(context), component, operation, error, safeContext);
    }

    static void record(Backend backend, String component, String operation, Throwable error,
                       Map<String, String> safeContext) {
        synchronized (LOCK) {
            CaptureState state = readLocked(backend, true);
            if (!state.active) return;
            DiagnosticEventBuffer.Event event = DiagnosticEventBuffer.event(
                    backend.wallMs(), component, operation, error, safeContext);
            String key = event.component + '|' + event.operation + '|' + event.exceptionClass
                    + '|' + event.context;
            long now = backend.elapsedMs();
            Long last = LAST_EVENT_AT.get(key);
            if (last != null && !DiagnosticCapturePolicy.shouldRecord(last, now, DEDUPE_MS)) return;
            LAST_EVENT_AT.put(key, now);
            File file = backend.eventFile();
            String existing = readBounded(file);
            if (existing == null) {
                existing = "";
                backend.markInterrupted();
            }
            DiagnosticEventBuffer.Result result = DiagnosticEventBuffer.append(existing, event);
            if (!write(file, result.jsonl)) {
                backend.markInterrupted();
                return;
            }
            if (result.truncated) backend.markTruncated();
        }
    }

    private static CaptureState readLocked(Backend backend, boolean repairMissingFile) {
        if (!backend.getBoolean("active", false)) return CaptureState.inactive();
        long wall = backend.getLong("started_wall", -1L);
        long elapsed = backend.getLong("started_elapsed", -1L);
        long nowWall = backend.wallMs();
        long nowElapsed = backend.elapsedMs();
        if (DiagnosticCapturePolicy.expired(wall, elapsed, nowWall, nowElapsed, TTL_MS)) {
            clearLocked(backend);
            return CaptureState.inactive();
        }
        boolean interrupted = backend.getBoolean("interrupted", false);
        File file = backend.eventFile();
        if (DiagnosticCapturePolicy.interruptedAfterRestore(true, file.exists()) && repairMissingFile) {
            interrupted = true;
            write(file, "");
            backend.markInterrupted();
        }
        String description = readDescription(backend.descriptionFile());
        if (!DiagnosticReportContract.validDescription(description)) {
            description = INTERRUPTED_MISSING_DESCRIPTION;
            interrupted = true;
            backend.markInterrupted();
        }
        backend.scheduleExpiry(TTL_MS - (nowElapsed - elapsed));
        return new CaptureState(
                true,
                backend.getString("report_id", ""),
                backend.getString("category", "other"),
                description,
                wall,
                elapsed,
                interrupted,
                backend.getBoolean("truncated", false)
        );
    }

    private static Handler mainHandler() {
        if (main == null) main = new Handler(Looper.getMainLooper());
        return main;
    }

    private static void scheduleExpiry(Context context, long delayMs) {
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        Handler handler = mainHandler();
        if (expiryTask != null) handler.removeCallbacks(expiryTask);
        expiryTask = () -> {
            synchronized (LOCK) {
                readLocked(androidBackend(app), false);
            }
        };
        handler.postDelayed(expiryTask, Math.max(1L, delayMs));
    }

    private static void cancelExpiry() {
        if (expiryTask != null && main != null) main.removeCallbacks(expiryTask);
        expiryTask = null;
    }

    private static String readBounded(File file) {
        try {
            if (!file.exists() || file.length() > DiagnosticEventBuffer.MAX_BYTES) return null;
            return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean write(File file, String value) {
        File temporary = new File(file.getParentFile(), file.getName() + ".tmp");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > DiagnosticEventBuffer.MAX_BYTES) return false;
        try (FileOutputStream output = new FileOutputStream(temporary, false)) {
            output.write(bytes);
        } catch (Throwable ignored) {
            temporary.delete();
            return false;
        }
        if (file.exists() && !file.delete()) {
            temporary.delete();
            return false;
        }
        return temporary.renameTo(file);
    }

    private static void clearLocked(Backend backend) {
        backend.cancelExpiry();
        LAST_EVENT_AT.clear();
        File event = backend.eventFile();
        event.delete();
        new File(event.getParentFile(), FILE_NAME + ".tmp").delete();
        backend.descriptionFile().delete();
        backend.clearPrefs();
    }

    private static Backend androidBackend(Context context) {
        return new Backend() {
            @Override public File eventFile() {
                return new File(context.getCacheDir(), FILE_NAME);
            }

            @Override public File descriptionFile() {
                return new File(context.getNoBackupFilesDir(), DESCRIPTION_FILE_NAME);
            }

            @Override public boolean getBoolean(String key, boolean fallback) {
                return prefs(context).getBoolean(key, fallback);
            }

            @Override public String getString(String key, String fallback) {
                return prefs(context).getString(key, fallback);
            }

            @Override public long getLong(String key, long fallback) {
                return prefs(context).getLong(key, fallback);
            }

            @Override public boolean commitStart(String reportId, String category, long wall,
                                                 long elapsed, boolean interrupted) {
                return prefs(context).edit()
                        .putBoolean("active", true)
                        .putString("report_id", reportId)
                        .putString("category", category)
                        .putLong("started_wall", wall)
                        .putLong("started_elapsed", elapsed)
                        .putBoolean("interrupted", interrupted)
                        .putBoolean("truncated", false)
                        .commit();
            }

            @Override public void markInterrupted() {
                prefs(context).edit().putBoolean("interrupted", true).apply();
            }

            @Override public void markTruncated() {
                prefs(context).edit().putBoolean("truncated", true).apply();
            }

            @Override public void clearPrefs() {
                prefs(context).edit().clear().commit();
            }

            @Override public long wallMs() {
                return System.currentTimeMillis();
            }

            @Override public long elapsedMs() {
                return SystemClock.elapsedRealtime();
            }

            @Override public void scheduleExpiry(long delayMs) {
                DiagnosticCaptureStore.scheduleExpiry(context, delayMs);
            }

            @Override public void cancelExpiry() {
                DiagnosticCaptureStore.cancelExpiry();
            }
        };
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean writeDescription(File file, String description) {
        byte[] bytes = description.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > DiagnosticReportContract.DESCRIPTION_BYTES) return false;
        try (FileOutputStream output = new FileOutputStream(file, false)) {
            output.write(bytes);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readDescription(File file) {
        try {
            if (!file.exists() || file.length() <= 0L
                    || file.length() > DiagnosticReportContract.DESCRIPTION_BYTES) return "";
            return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static final class CaptureState {
        public final boolean active;
        public final String reportId;
        public final String category;
        public final String description;
        public final long startedAtWallMs;
        public final long startedAtElapsedMs;
        public final boolean interrupted;
        public final boolean truncated;

        CaptureState(boolean active, String reportId, String category, String description,
                     long startedAtWallMs, long startedAtElapsedMs, boolean interrupted,
                     boolean truncated) {
            this.active = active;
            this.reportId = reportId;
            this.category = category;
            this.description = description;
            this.startedAtWallMs = startedAtWallMs;
            this.startedAtElapsedMs = startedAtElapsedMs;
            this.interrupted = interrupted;
            this.truncated = truncated;
        }

        static CaptureState inactive() {
            return new CaptureState(false, "", "other", "", 0L, 0L, false, false);
        }
    }

    public static final class FinishedCapture {
        public final String reportId;
        public final String category;
        public final String description;
        public final long startedAtWallMs;
        public final long finishedAtWallMs;
        public final String outcome;
        public final boolean interrupted;
        public final boolean truncated;
        public final String eventsJsonl;

        public FinishedCapture(String reportId, String category, String description,
                        long startedAtWallMs, long finishedAtWallMs, String outcome,
                        boolean interrupted, boolean truncated, String eventsJsonl) {
            this.reportId = reportId;
            this.category = category;
            this.description = description;
            this.startedAtWallMs = startedAtWallMs;
            this.finishedAtWallMs = finishedAtWallMs;
            this.outcome = outcome;
            this.interrupted = interrupted;
            this.truncated = truncated;
            this.eventsJsonl = eventsJsonl;
        }
    }
}
