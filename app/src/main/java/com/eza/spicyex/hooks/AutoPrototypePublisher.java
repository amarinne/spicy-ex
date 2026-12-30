package com.eza.spicyex.hooks;

import com.eza.spicyex.lyrics.DisplayLayoutGroup;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import com.eza.spicyex.auto.AutoPrototypeClient;
import com.eza.spicyex.auto.AutoPrototypePolicy;
import com.eza.spicyex.auto.AutoLyricPresentation;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.ChineseCharacterForm;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import com.eza.spicyex.lyrics.SyllableSegment;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static com.eza.spicyex.lyrics.LyricUtils.safe;

/** Shares the existing session's current timed row; it does not fetch or process another document. */
public final class AutoPrototypePublisher implements LyricsSessionManager.Listener {
    private static final int MAX_METADATA = 512;
    private static final int MAX_CREDIT = 8192;

    private final AutoPrototypeClient client;
    private final Context context;
    private final com.eza.spicyex.settings.SettingsStore settings;
    private final LyricsSessionManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker;
    private LyricsSessionManager.SessionSubscription subscription;
    private LyricsSessionManager.PollingDemandLease lease;
    private LyricsDocument document;
    private LyricsSessionManager.Snapshot lastSnapshot;
    private int generation = -1;
    private String trackUri = "";
    private volatile Bundle latest;
    private boolean enabled;
    private boolean observingHost;
    private final SharedPreferences preferences;
    private ScheduledFuture<?> heartbeat;
    private volatile int lifecycle;
    private volatile int configurationRevision;
    private int sentConfigurationRevision = -1;
    private final android.content.BroadcastReceiver hostObserver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, android.content.Intent intent) { beginPublication(); }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (preferences, key) -> {
                if (com.eza.spicyex.Settings.AUTO_ENABLED.key.equals(key))
                    main.post(this::readEnabled);
                if (com.eza.spicyex.Settings.CHINESE_CHARACTER_FORM.key.equals(key))
                    main.post(this::refreshCharacterForm);
                if (com.eza.spicyex.Settings.SYNC_OFFSET_MS.key.equals(key))
                    main.post(this::refreshSyncOffset);
                if (isAutoDisplaySettingKey(key)) main.post(() -> configurationRevision++);
                // The enabled heartbeat reads the display-setting choices before publication.
            };

    public static boolean isAutoDisplaySettingKey(String key) {
        return com.eza.spicyex.Settings.AUTO_SECONDARY_TEXT.key.equals(key)
                || com.eza.spicyex.Settings.AUTO_DUET.key.equals(key);
    }

    AutoPrototypePublisher(Context context, LyricsSessionManager manager) {
        this(context, manager, new AutoPrototypeClient(context), Executors.newSingleThreadScheduledExecutor(
                task -> new Thread(task, "SpicyAutoPublisher")));
    }
    AutoPrototypePublisher(Context context, LyricsSessionManager manager, AutoPrototypeClient client,
            ScheduledExecutorService worker) {
        this.client = client;
        this.worker = worker;
        this.context = context;
        this.manager = manager;
        this.settings = new com.eza.spicyex.settings.SettingsStore(context);
        preferences = context.getSharedPreferences(com.eza.spicyex.settings.SpotifyPlusConfig.PREFS_NAME, Context.MODE_PRIVATE);
    }
    void start() {
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        main.post(this::readEnabled);
    }
    private void readEnabled() { setEnabled(settings.get(com.eza.spicyex.Settings.AUTO_ENABLED)); }
    private ChineseCharacterForm characterForm() {
        return ChineseCharacterForm.fromSetting(settings.get(com.eza.spicyex.Settings.CHINESE_CHARACTER_FORM));
    }
    private void refreshCharacterForm() {
        if (!enabled || document == null || lastSnapshot == null) return;
        ChineseCharacterForm form = characterForm();
        if (document.chineseCharacterForm == form) return;
        document.chineseCharacterForm = form;
        LyricTimeline.applySyncedRows(document);
        publish(lastSnapshot);
    }
    private int syncOffsetMs() {
        return settings.get(com.eza.spicyex.Settings.SYNC_OFFSET_MS);
    }
    private void refreshSyncOffset() {
        if (!enabled || lastSnapshot == null) return;
        publish(lastSnapshot);
    }
    static LyricsDocument projectDocument(LyricsDocument source, ChineseCharacterForm form) {
        LyricsDocument copy = LyricsDocument.copyOf(source);
        if (copy == null) return null;
        copy.chineseCharacterForm = form;
        LyricTimeline.applySyncedRows(copy);
        return copy;
    }
    private Bundle configuration(boolean on) {
        Bundle desired = new Bundle();
        desired.putBoolean("enabled", on);
        com.eza.spicyex.auto.AutoDisplaySettings.write(desired, settings);
        return desired;
    }
    private void beginPublication() {
        if (!enabled || heartbeat != null) return;
        int version = ++lifecycle;
        worker.execute(() -> sentConfigurationRevision = -1);
        long deadline = SystemClock.elapsedRealtime() + 4000;
        heartbeat = worker.scheduleWithFixedDelay(() -> heartbeat(version, deadline), 0, 100, TimeUnit.MILLISECONDS);
    }
    private void heartbeat(int version, long deadline) {
        if (version != lifecycle) return;
        try {
            Bundle reply;
            int revision = configurationRevision;
            Bundle value = latest;
            if (sentConfigurationRevision != revision) {
                reply = client.call("configure", configuration(true));
                if (reply != null) sentConfigurationRevision = revision;
            } else if (value != null) {
                Bundle packet = new Bundle(value);
                com.eza.spicyex.auto.AutoDisplaySettings.write(packet, settings);
                reply = client.call("publish", packet);
            } else reply = client.call("status", null);
            if (reply != null && reply.getBoolean("hostActive")) {
                main.post(() -> {
                    if (version != lifecycle || lease != null) return;
                    lease = manager.acquirePollingDemand();
                    subscription = manager.subscribe(this);
                });
            } else if (reply != null || SystemClock.elapsedRealtime() >= deadline)
                main.post(() -> { if (version == lifecycle) stopPublication(); });
        } catch (Throwable error) {
            // Fail closed once. A fresh host notification is the only reconnect demand.
            main.post(() -> { if (version == lifecycle) stopPublication(); });
        }
    }
    private void stopPublication() {
        ++lifecycle;
        if (heartbeat != null) heartbeat.cancel(false);
        heartbeat = null;
        if (subscription != null) subscription.close();
        if (lease != null) lease.close();
        subscription = null; lease = null; document = null; lastSnapshot = null; latest = null; generation = -1; trackUri = "";
        worker.execute(client::close);
    }
    private void disable(int version, long deadline) {
        if (version != lifecycle) return;
        boolean delivered = false;
        try { delivered = client.call("configure", configuration(false)) != null; }
        catch (Throwable error) {
            com.eza.spicyex.xposed.platform.XpLog.log("[SpicyAuto] disable " + error.getClass().getSimpleName());
        }
        if (version != lifecycle) return;
        if (delivered || SystemClock.elapsedRealtime() >= deadline) client.close();
        else worker.schedule(() -> disable(version, deadline), 100, TimeUnit.MILLISECONDS);
    }
    private void setEnabled(boolean on) {
        if (enabled == on) return;
        enabled = on;
        if (on) {
            observeHost();
        } else {
            if (observingHost) context.unregisterReceiver(hostObserver);
            observingHost = false;
            stopPublication();
            int version = lifecycle;
            long deadline = SystemClock.elapsedRealtime() + 4000;
            worker.execute(() -> disable(version, deadline));
        }
    }
    private boolean observeHost() {
        if (observingHost) return true;
        try {
            android.content.IntentFilter filter = new android.content.IntentFilter(
                    com.eza.spicyex.auto.AutoPrototypeProvider.HOST_ACTION);
            filter.addDataScheme("content");
            // The module's signature permission authenticates the sender. The URI grant in its
            // notice makes the provider visible before Spotify binds, even on a cold start.
            if (android.os.Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(hostObserver, filter,
                        com.eza.spicyex.auto.AutoPrototypeProvider.HOST_PERMISSION, main, Context.RECEIVER_EXPORTED);
            else context.registerReceiver(hostObserver, filter,
                    com.eza.spicyex.auto.AutoPrototypeProvider.HOST_PERMISSION, main);
            observingHost = true;
        } catch (RuntimeException unavailable) {
            // Auto is optional. Receiver registration must never crash Spotify.
        }
        return observingHost;
    }
    @Override public void onSessionChanged(LyricsSessionManager.Snapshot s) {
        if (!enabled || lease == null || s.generation < generation) return;
        if (!AutoPrototypePolicy.sameSession(generation, trackUri, s.generation, s.trackUri)) { generation = s.generation; document = null; }
        trackUri = s.trackUri;
        lastSnapshot = s;
        publish(s);
    }
    @Override public void onDocumentChanged(LyricsSessionManager.Snapshot s, LyricsDocument d) {
        if (!enabled || lease == null || !AutoPrototypePolicy.sameSession(generation, trackUri, s.generation, s.trackUri)) return;
        document = com.eza.spicyex.auto.AutoResponseCredit.documentAllowed(d, System.currentTimeMillis())
                ? projectDocument(d, characterForm()) : null;
        lastSnapshot = s;
        publish(s);
    }
    private void publish(LyricsSessionManager.Snapshot s) {
        if (!com.eza.spicyex.auto.AutoResponseCredit.documentAllowed(document, System.currentTimeMillis())) document = null;
        long pos = Math.max(0L, s.positionMs + syncOffsetMs());
        Bundle b = new Bundle();
        // The provider rejects oversized metadata, and one rejected packet ends publication.
        b.putString("trackUri", safe(s.trackUri, MAX_METADATA));
        b.putString("title", s.track == null ? "" : safe(s.track.title, MAX_METADATA));
        b.putString("artist", s.track == null ? "" : safe(s.track.artist, MAX_METADATA));
        b.putInt("generation", s.generation); b.putBoolean("playing", s.playing);
        b.putDouble("playbackRate", s.playbackRate);
        b.putLong("sampledAt", s.sampledAtMs); b.putLong("positionMs", pos);
        b.putBoolean("documentResolved", document != null);
        boolean org = com.eza.spicyex.lyrics.SpicyOrgPolicy.isRestricted(document);
        b.putBoolean("orgSource", org);
        b.putLong("creditFetchedAtMs", org ? document.spicyOrgFetchedAtMs : 0);
        b.putString("creditWriters", document == null ? "" : safe(document.songWriters, MAX_CREDIT));
        ArrayList<String> creditLabels = new ArrayList<>(), creditUrls = new ArrayList<>();
        if (org) for (com.eza.spicyex.lyrics.render.SpicyOrgAttribution.Credit credit
                : com.eza.spicyex.lyrics.render.SpicyOrgAttribution.credits(document)) {
            creditLabels.add(credit.label); creditUrls.add(credit.url);
        }
        b.putStringArrayList("creditLabels", creditLabels);
        b.putStringArrayList("creditUrls", creditUrls);
        long nextVocal = Long.MAX_VALUE, firstVocal = Long.MAX_VALUE;
        if (document != null) for (AppliedLine row : document.appliedLines)
            if (row != null && !row.dotLine && !row.bgLine && row.text != null && !row.text.trim().isEmpty()) {
                firstVocal = Math.min(firstVocal, row.startMs);
                if (row.startMs > pos) nextVocal = Math.min(nextVocal, row.startMs);
            }
        long lastVocal = lastVocalEndMs(document);
        b.putLong("nextVocalStartMs", nextVocal);
        b.putLong("firstVocalStartMs", firstVocal);
        b.putLong("lastVocalEndMs", lastVocal);
        b.putBoolean("hasSyncedLyrics", AutoLyricPresentation.hasSyncedLyrics(document));
        int index = AutoLyricPresentation.rowAt(document, pos);
        AppliedLine line = index < 0 ? null : document.appliedLines.get(index);
        encodeRow(b, line, index);
        int duet = document != null && index >= 0
                ? com.eza.spicyex.auto.AutoDuetLayout.concurrentRowAt(document.appliedLines, index, pos)
                : -1;
        if (duet >= 0) {
            Bundle companion = new Bundle();
            encodeRow(companion, document.appliedLines.get(duet), duet);
            companion.putString("presentation", AutoLyricPresentation.mode(document, duet));
            b.putBundle("duet", companion);
        }
        b.putBoolean("vocalActive", AutoLyricPresentation.vocalActiveAt(document, pos));
        b.putString("presentation", AutoLyricPresentation.mode(document, index));
        NextTransition transition = findNextTransition(document, pos, index, duet);
        if (transition != null) {
            b.putBundle("next", encodeNext(document, transition));
            b.putLong("nextAtMs", transition.atMs);
        }
        // Every row update carries the current selection; the provider keeps the old one when a
        // packet omits it, but sending it keeps the display settings current without the heartbeat.
        com.eza.spicyex.auto.AutoDisplaySettings.write(b, settings);
        latest = b;
    }

    /** Prefetched future row or duet transition at an exact timeline boundary. */
    public static final class NextTransition {
        public final long atMs;
        public final int rowIndex;
        public final int duetIndex;

        public NextTransition(long atMs, int rowIndex, int duetIndex) {
            this.atMs = atMs;
            this.rowIndex = rowIndex;
            this.duetIndex = duetIndex;
        }
    }

    /**
     * Earliest future boundary after {@code pos} where either the primary row or its active duet
     * companion changes. Scans both start and end timestamps in ascending order so a backing vocal
     * boundary never hides either a duet change or the following lead line.
     */
    public static NextTransition findNextTransition(LyricsDocument document, long pos, int currentIndex, int currentDuet) {
        if (document == null || document.appliedLines == null || document.appliedLines.isEmpty()) return null;
        int n = document.appliedLines.size();
        long[] candidates = new long[n * 2];
        int count = 0;
        for (int i = 0; i < n; i++) {
            AppliedLine row = document.appliedLines.get(i);
            if (row == null) continue;
            if (row.startMs > pos) candidates[count++] = row.startMs;
            if (row.endMs > pos) candidates[count++] = row.endMs;
        }
        if (count == 0) return null;
        java.util.Arrays.sort(candidates, 0, count);
        long prev = Long.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            long t = candidates[i];
            if (t == prev) continue;
            prev = t;
            int nextIndex = AutoLyricPresentation.rowAt(document, t);
            if (nextIndex < 0) continue;
            int nextDuet = com.eza.spicyex.auto.AutoDuetLayout.concurrentRowAt(document.appliedLines, nextIndex, t);
            if (nextIndex != currentIndex || nextDuet != currentDuet) {
                return new NextTransition(t, nextIndex, nextDuet);
            }
        }
        return null;
    }

    /** Encodes a prefetched transition row, including or omitting {@code duet} to match {@code transition.duetIndex}. */
    public static Bundle encodeNext(LyricsDocument document, NextTransition transition) {
        Bundle next = new Bundle();
        encodeRow(next, document.appliedLines.get(transition.rowIndex), transition.rowIndex);
        next.putBoolean("vocalActive", AutoLyricPresentation.vocalActiveAt(document, transition.atMs));
        next.putString("presentation", AutoLyricPresentation.mode(document, transition.rowIndex));
        if (transition.duetIndex >= 0) {
            Bundle companion = new Bundle();
            encodeRow(companion, document.appliedLines.get(transition.duetIndex), transition.duetIndex);
            companion.putString("presentation", AutoLyricPresentation.mode(document, transition.duetIndex));
            next.putBundle("duet", companion);
        }
        return next;
    }

    /**
     * Final vocal timestamp in the document, aligned with {@link com.eza.spicyex.lyrics.render.ResponseCreditOutro#lastVocalEndMs}:
     * includes trailing background vocals and {@code sourceLine.backgroundLines} so an outro or
     * native-artwork release does not cut off a trailing backing vocal.
     */
    public static long lastVocalEndMs(LyricsDocument document) {
        long end = 0;
        if (document == null || document.appliedLines == null) return 0;
        for (AppliedLine row : document.appliedLines) {
            if (row == null || row.dotLine) continue;
            if (row.text != null && !row.text.trim().isEmpty()) {
                end = Math.max(end, LyricTimeline.fillEndMs(row));
            }
            if (row.sourceLine != null && row.sourceLine.backgroundLines != null) {
                for (com.eza.spicyex.lyrics.BackgroundLine background : row.sourceLine.backgroundLines) {
                    if (background != null) end = Math.max(end, background.endMs);
                }
            }
        }
        return end;
    }
    private static void encodeRow(Bundle b, AppliedLine line, int index) {
        b.putInt("lineIndex", index);
        b.putString("line", line == null || line.dotLine ? "" : line.text);
        b.putString("secondary", com.eza.spicyex.lyrics.render.LyricsRowViewFactory.displayTranslation(line));
        b.putString("romanized", com.eza.spicyex.lyrics.render.LyricsRowViewFactory.displayReading(line));
        b.putLong("lineStartMs", line == null ? 0 : line.startMs);
        b.putLong("lineEndMs", line == null ? 0 : LyricTimeline.fillEndMs(line));
        b.putBoolean("lineLevelSync", line != null && (line.syntheticWords || line.words.isEmpty()));
        java.util.List<DisplayLayoutGroup> groups =
                line == null ? java.util.Collections.emptyList()
                        : line.japaneseReading != null ? com.eza.spicyex.lyrics.render.DisplayLayoutGroupPlanner.forLine(line)
                        : com.eza.spicyex.lyrics.SpicyTextDetection.hasKana(line.text)
                        ? com.eza.spicyex.lyrics.render.JapaneseScriptRunGrouping.forText(line.text)
                        : java.util.Collections.emptyList();
        int[] ranges = new int[Math.min(512, groups.size()) * 2];
        for (int i = 0; i < ranges.length / 2; i++) {
            ranges[i * 2] = groups.get(i).start; ranges[i * 2 + 1] = groups.get(i).end;
        }
        b.putIntArray("layoutGroups", ranges);
        ArrayList<Bundle> words = new ArrayList<>();
        if (line != null && !line.syntheticWords) for (SyllableSegment word : line.words) {
            if (words.size() >= 128) break;
            Bundle encoded = new Bundle();
            encoded.putString("text", word.text); encoded.putString("romanized", word.romanizedText);
            encoded.putLong("startMs", word.startMs); encoded.putLong("endMs", word.endMs);
            encoded.putBoolean("boundaryAfter", word.boundaryAfter);
            if (word.canonicalStartCp >= 0 && word.canonicalEndCp > word.canonicalStartCp
                    && word.canonicalEndCp <= line.text.codePointCount(0, line.text.length())) {
                encoded.putInt("sourceStart", line.text.offsetByCodePoints(0, word.canonicalStartCp));
                encoded.putInt("sourceEnd", line.text.offsetByCodePoints(0, word.canonicalEndCp));
            }
            words.add(encoded);
        }
        b.putParcelableArrayList("words", words);
    }

}
