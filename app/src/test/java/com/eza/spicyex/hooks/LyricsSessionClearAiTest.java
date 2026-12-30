package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import android.os.Handler;
import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.cache.CacheClearKind;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessingSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.LayerAuthority;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.lyrics.session.LayerProvenance;
import com.eza.spicyex.lyrics.session.LayerStatus;
import com.eza.spicyex.lyrics.session.LyricSession;
import com.eza.spicyex.lyrics.session.MeaningArtifact;
import com.eza.spicyex.lyrics.session.MeaningEntry;
import com.eza.spicyex.lyrics.session.SoundArtifact;
import com.eza.spicyex.lyrics.session.SoundEntry;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.junit.Test;

/** Removing AI output leaves the song on its local readings and Google translation, not blank. */
public class LyricsSessionClearAiTest {
    private static final String URI = "spotify:track:1111111111111111111111";
    private final FakeAndroidContext context = new FakeAndroidContext();
    private final Queue lanes = new Queue();
    private LyricsSessionManager manager;
    private LyricsDocument document;
    private LyricsDocument published;

    @Test public void clearingAiKeepsReadingsTheEnginesProduced() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        lanes.drain();
        SoundArtifact local = (SoundArtifact) session().sound.artifact;
        assertFalse(local.isEmpty());

        manager.clearCache(CacheClearKind.AI);
        assertSame("nothing here came from AI", local, session().sound.artifact);
        assertSame("running work still addresses this document", document, field("document").get(manager));
    }

    @Test public void clearingAiDropsOnlyTheRowsAiRead() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        lanes.drain();
        mixAiRowIntoReadings();

        manager.clearCache(CacheClearKind.AI);
        assertEquals(Collections.singletonList(row(0)), new ArrayList<>(session().sound.artifact.rowIds()));
        assertEquals(LayerAuthority.DETERMINISTIC, session().sound.authority);
    }

    @Test public void restoringReadingsKeepsTheEnginesRows() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        lanes.drain();
        mixAiRowIntoReadings();

        manager.restoreLayer(LayerKind.SOUND);
        assertEquals(Collections.singletonList(row(0)), new ArrayList<>(session().sound.artifact.rowIds()));
    }

    @Test public void clearingAiFallsBackToTheGoogleTranslation() throws Exception {
        start();
        CanonicalBase base = session().base;
        MeaningArtifact google = new MeaningArtifact(base.digest, "google",
                new LayerProvenance(LayerAuthority.MACHINE, "google_unofficial", "google", 0L),
                Collections.singletonList(new MeaningEntry(row(0), "From Google", "en")), false);
        MeaningArtifact ai = new MeaningArtifact(base.digest, "ai",
                new LayerProvenance(LayerAuthority.AI, "test", "ai", 0L),
                Collections.singletonList(new MeaningEntry(row(0), "From AI", "en")), false)
                .withGoogleBaseline(google);
        field("session").set(manager, session().withMeaning(
                session().meaning.withArtifact(LayerStatus.READY, ai, "")));

        manager.clearCache(CacheClearKind.AI);
        assertEquals("From Google", published.lines.get(0).translatedText);
    }

    @Test public void clearingAiDoesNotStrandAReadingRun() throws Exception {
        start();
        manager.refreshLayer(LayerKind.SOUND);
        assertEquals(LayerStatus.PROCESSING, session().sound.status);

        manager.clearCache(CacheClearKind.AI);
        lanes.drain();
        assertEquals(LayerStatus.READY, session().sound.status);
        assertFalse(session().sound.artifact.isEmpty());
    }

    @Test public void oneFailingSurfaceDoesNotStarveTheOthers() throws Exception {
        start();
        List<String> reached = new ArrayList<>();
        manager.subscribe(new LyricsSessionManager.Listener() {
            private boolean live;
            @Override public void onSessionChanged(LyricsSessionManager.Snapshot snapshot) { }
            @Override public void onDocumentChanged(LyricsSessionManager.Snapshot snapshot, LyricsDocument doc) {
                if (live) throw new IllegalStateException("surface failed");
                live = true;
            }
        });
        manager.subscribe(new LyricsSessionManager.Listener() {
            @Override public void onSessionChanged(LyricsSessionManager.Snapshot snapshot) { }
            @Override public void onDocumentChanged(LyricsSessionManager.Snapshot snapshot, LyricsDocument doc) {
                reached.add(doc.trackId);
            }
        });
        reached.clear();
        manager.restoreLayer(LayerKind.MEANING);
        assertEquals(1, reached.size());
    }

    private void mixAiRowIntoReadings() throws Exception {
        SoundArtifact local = (SoundArtifact) session().sound.artifact;
        List<SoundEntry> rows = new ArrayList<>();
        rows.add(local.sound(row(0)));
        rows.add(SoundEntry.line(row(1), "AI reading", ""));
        field("session").set(manager, session().withSound(session().sound.withArtifact(LayerStatus.READY,
                new SoundArtifact(session().base.digest, local.configId,
                        new LayerProvenance(LayerAuthority.AI, "test", "ai", 0L), rows, false), "")));
    }

    private void start() throws Exception {
        SettingsStore settings = new SettingsStore(context);
        settings.put(Settings.TRANSLITERATION_ENABLED, true);
        settings.put(Settings.KOREAN_ROMANIZATION, KoreanDisplayMode.RR_STANDARD.value);
        Handler main = new Handler();
        LyricsSecondaryProcessor processor = new LyricsSecondaryProcessor(context, new OkHttpClient(),
                lanes, lanes, lanes, lanes, main, 1);
        manager = new LyricsSessionManager(context, main, new LyricsSecondaryProcessingSession(context,
                SpotifyPlusConfig.from(context), processor, 1, "test"), null, () -> 0L);
        LyricsSessionPolicy policy = (LyricsSessionPolicy) field("policy").get(manager);
        policy.adoptTrack(URI);
        document = new LyricsDocument();
        document.trackId = URI;
        document.type = "Line";
        document.language = "ko";
        document.romanizationPending = true;
        for (String text : new String[]{"같이 걸었던 길", "우리의 노래"}) {
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = document.lines.size() * 3000L;
            line.endMs = line.startMs + 3000L;
            document.lines.add(line);
        }
        field("track").set(manager, new SpotifyTrack("T", "A", "B", URI, 0L, "#000000", 0L, null, 9000L, true));
        field("document").set(manager, document);
        field("canonicalSource").set(manager, LyricsDocument.copyOf(document));
        field("session").set(manager, LyricSession.of(CanonicalBase.fromDocument(URI, document), policy.generation(), 1));
        manager.subscribe(new LyricsSessionManager.Listener() {
            @Override public void onSessionChanged(LyricsSessionManager.Snapshot snapshot) { }
            @Override public void onDocumentChanged(LyricsSessionManager.Snapshot snapshot, LyricsDocument doc) {
                published = doc;
            }
        });
    }

    private String row(int index) throws Exception { return session().base.rowAt(index).rowId; }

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
