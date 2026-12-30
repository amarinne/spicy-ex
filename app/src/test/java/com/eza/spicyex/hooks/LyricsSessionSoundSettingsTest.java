package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.os.Handler;
import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SecondaryDisplayText;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessingSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerStatus;
import com.eza.spicyex.lyrics.session.LyricSession;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.junit.Test;

/** Subscribers such as HyperGlow follow a reading-mode change without waiting for the next track. */
public class LyricsSessionSoundSettingsTest {
    private static final String URI = "spotify:track:1111111111111111111111";
    private final FakeAndroidContext context = new FakeAndroidContext();
    private final SettingsStore settings = new SettingsStore(context);
    private final QueuedExecutor worker = new QueuedExecutor();
    private LyricsSessionManager manager;
    private String reading = "";
    private int publications;

    @Test public void aModeChangeReachesSubscribersOnce() throws Exception {
        start(KoreanDisplayMode.RR_STANDARD);
        worker.drain();
        String standard = reading;
        assertFalse(standard.isEmpty());

        settings.put(Settings.KOREAN_ROMANIZATION, KoreanDisplayMode.VN_PRONUNCIATION.value);
        manager.refreshSoundForSettings();
        worker.drain();
        assertNotEquals(standard, reading);
        assertFalse(reading.isEmpty());

        int settled = publications;
        manager.refreshSoundForSettings();
        worker.drain();
        assertEquals("the same settings must not run the lane again", settled, publications);
    }

    @Test public void aChangeWhileReadingsAreProcessingDoesNotStrandTheLayer() throws Exception {
        start(KoreanDisplayMode.RR_STANDARD);
        settings.put(Settings.KOREAN_ROMANIZATION, KoreanDisplayMode.VN_PRONUNCIATION.value);
        worker.drain();
        assertEquals("the outdated run is refused", LayerStatus.PROCESSING, session().sound.status);

        manager.refreshSoundForSettings();
        worker.drain();
        assertEquals(LayerStatus.READY, session().sound.status);
        assertFalse(reading.isEmpty());
    }

    @Test public void turningReadingsOffClearsThem() throws Exception {
        start(KoreanDisplayMode.RR_STANDARD);
        worker.drain();
        assertFalse(reading.isEmpty());

        settings.put(Settings.TRANSLITERATION_ENABLED, false);
        manager.refreshSoundForSettings();
        worker.drain();
        assertEquals("", reading);
    }

    /** The chip cycle keeps the mode on "cycle" and moves only its remembered step. */
    @Test public void everySettingInTheReadingIdentityIsWatched() throws Exception {
        LyricsDocument doc = new LyricsDocument();
        doc.language = "ko";
        settings.put(Settings.KOREAN_ROMANIZATION, "cycle");
        settings.put(Settings.LAST_KOREAN_CYCLE_MODE, KoreanDisplayMode.RR_STANDARD.value);
        String before = LyricsDocumentProcessor.currentSoundConfigId(context, doc);
        settings.put(Settings.LAST_KOREAN_CYCLE_MODE, KoreanDisplayMode.VN_PRONUNCIATION.value);
        assertNotEquals(before, LyricsDocumentProcessor.currentSoundConfigId(context, doc));
        assertTrue(LyricsSessionManager.SOUND_SETTING_KEYS.containsAll(Arrays.asList(
                Settings.LAST_KOREAN_CYCLE_MODE.key, Settings.LAST_CHINESE_CYCLE_MODE.key,
                Settings.LAST_CYRILLIC_CYCLE_MODE.key, Settings.SOURCE_LANGUAGE_MODE.key,
                Settings.SOURCE_LANGUAGE.key)));
    }

    private void start(KoreanDisplayMode mode) throws Exception {
        settings.put(Settings.TRANSLITERATION_ENABLED, true);
        settings.put(Settings.KOREAN_ROMANIZATION, mode.value);
        Handler main = new Handler();
        LyricsSecondaryProcessor processor = new LyricsSecondaryProcessor(context, new OkHttpClient(),
                worker, worker, worker, worker, main, 1);
        manager = new LyricsSessionManager(context, main, new LyricsSecondaryProcessingSession(context,
                SpotifyPlusConfig.from(context), processor, 1, "test"), null, () -> 0L);
        LyricsSessionPolicy policy = (LyricsSessionPolicy) field("policy").get(manager);
        policy.adoptTrack(URI);
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = URI;
        doc.type = "Line";
        doc.language = "ko";
        doc.romanizationPending = true;
        LyricsLine line = new LyricsLine();
        line.text = "같이 걸었던 길";
        line.endMs = 3000;
        doc.lines.add(line);
        field("track").set(manager, new SpotifyTrack("T", "A", "B", URI, 0L, "#000000", 0L, null, 9000L, true));
        field("document").set(manager, doc);
        field("canonicalSource").set(manager, LyricsDocument.copyOf(doc));
        field("session").set(manager, LyricSession.of(CanonicalBase.fromDocument(URI, doc), policy.generation(), 1));
        manager.subscribe(new LyricsSessionManager.Listener() {
            @Override public void onSessionChanged(LyricsSessionManager.Snapshot snapshot) { }
            @Override public void onDocumentChanged(LyricsSessionManager.Snapshot snapshot, LyricsDocument published) {
                publications++;
                LyricTimeline.applySyncedRows(published);
                reading = SecondaryDisplayText.reading(published.appliedLines.get(0));
            }
        });
        manager.refreshLayer(LayerKind.SOUND);
    }

    private LyricSession session() throws Exception { return (LyricSession) field("session").get(manager); }

    private static Field field(String name) throws Exception {
        Field field = LyricsSessionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class QueuedExecutor extends AbstractExecutorService {
        private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        void drain() { for (Runnable next; (next = queue.poll()) != null; ) next.run(); }
        @Override public void execute(Runnable command) { queue.add(command); }
        @Override public void shutdown() { }
        @Override public List<Runnable> shutdownNow() { return Collections.emptyList(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
