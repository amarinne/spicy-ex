package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.os.Handler;
import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.DetectionResult;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ScriptClassifier;
import com.eza.spicyex.lyrics.processing.LyricsDetectionSession;
import com.eza.spicyex.lyrics.processing.LyricsMeaningLane;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessingSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.DetectionArtifact;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerRunCoalescer;
import com.eza.spicyex.lyrics.session.LayerStatus;
import com.eza.spicyex.lyrics.session.LyricSession;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.junit.After;
import org.junit.Test;

/** Refreshing one layer while a song is still being detected must not cost the other layer. */
public class LyricsSessionRefreshDuringDetectionTest {
    private static final String URI = "spotify:track:1111111111111111111111";
    private final FakeAndroidContext context = new FakeAndroidContext();
    private final Queue detection = new Queue();
    private final Queue soundLanes = new Queue();
    private final Queue meaningLanes = new Queue();
    private LyricsSessionManager manager;

    @After public void clearCoalescer() throws Exception {
        Field field = LyricsMeaningLane.class.getDeclaredField("COALESCER");
        field.setAccessible(true);
        ((LayerRunCoalescer) field.get(null)).clear();
    }

    @Test public void refreshingTranslationStillReadsTheSong() throws Exception {
        start();
        manager.refreshLayer(LayerKind.MEANING);
        detection.drain();
        soundLanes.drain();
        assertEquals(LayerStatus.READY, session().sound.status);
    }

    @Test public void refreshingReadingsStillStartsTranslation() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        detection.drain();
        assertEquals(LayerStatus.PROCESSING, session().meaning.status);
    }

    @Test public void aRefreshedLayerIsNotStartedAgainByDetection() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        soundLanes.drain();
        Object settled = session().sound;
        assertEquals(LayerStatus.READY, session().sound.status);
        detection.drain();
        assertEquals("detection only starts what is still waiting", settled, session().sound);
        assertNotEquals(LayerStatus.ABSENT, session().meaning.status);
    }

    private void start() throws Exception {
        SettingsStore settings = new SettingsStore(context);
        settings.put(Settings.TRANSLITERATION_ENABLED, true);
        settings.put(Settings.TRANSLATION_ENABLED, true);
        settings.put(Settings.KOREAN_ROMANIZATION, KoreanDisplayMode.RR_STANDARD.value);
        Constructor<LyricsDetectionSession> constructor = LyricsDetectionSession.class.getDeclaredConstructor(
                android.content.Context.class, Executor.class, LyricsDetectionSession.Poster.class,
                LyricsDetectionSession.Cache.class, LyricsDetectionSession.Detector.class);
        constructor.setAccessible(true);
        LyricsDetectionSession detector = constructor.newInstance(context, detection,
                (LyricsDetectionSession.Poster) Runnable::run, new LyricsDetectionSession.Cache() {
                    public DetectionArtifact restore(android.content.Context c, CanonicalBase b) { return null; }
                    public boolean save(android.content.Context c, CanonicalBase b, DetectionArtifact a) { return false; }
                }, (LyricsDetectionSession.Detector) (text, known) -> DetectionResult.detected(
                        "", text, ScriptClassifier.ScriptClass.KOREAN, "ko", 1d));
        Handler main = new Handler();
        LyricsSecondaryProcessor processor = new LyricsSecondaryProcessor(context, new OkHttpClient(),
                soundLanes, soundLanes, meaningLanes, meaningLanes, main, 1);
        manager = new LyricsSessionManager(context, main, new LyricsSecondaryProcessingSession(context,
                SpotifyPlusConfig.from(context), processor, 1, "test"), detector, () -> 0L);
        LyricsSessionPolicy policy = (LyricsSessionPolicy) field("policy").get(manager);
        policy.adoptTrack(URI);
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = URI;
        doc.type = "Line";
        doc.language = "ko";
        doc.romanizationPending = true;
        doc.translationPending = true;
        LyricsLine line = new LyricsLine();
        line.text = "같이 걸었던 길";
        line.endMs = 3000;
        doc.lines.add(line);
        SpotifyTrack track = new SpotifyTrack("T", "A", "B", URI, 0L, "#000000", 0L, null, 9000L, true);
        field("track").set(manager, track);
        field("document").set(manager, doc);
        field("canonicalSource").set(manager, LyricsDocument.copyOf(doc));
        field("session").set(manager, LyricSession.of(CanonicalBase.fromDocument(URI, doc), policy.generation(), 1));
        Method detect = LyricsSessionManager.class.getDeclaredMethod("startDetection",
                SpotifyTrack.class, LyricsDocument.class, int.class);
        detect.setAccessible(true);
        detect.invoke(manager, track, doc, policy.generation());
    }

    private LyricSession session() throws Exception { return (LyricSession) field("session").get(manager); }

    private static Field field(String name) throws Exception {
        Field field = LyricsSessionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Queue extends AbstractExecutorService {
        private final ArrayDeque<Runnable> work = new ArrayDeque<>();
        void drain() { for (Runnable next; (next = work.poll()) != null; ) next.run(); }
        @Override public void execute(Runnable command) { work.add(command); }
        @Override public void shutdown() { }
        @Override public List<Runnable> shutdownNow() { return Collections.emptyList(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
