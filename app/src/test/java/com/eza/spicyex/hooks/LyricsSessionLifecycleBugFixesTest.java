package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.CatalogSource;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.processing.LyricsDetectionSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessingSession;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import okhttp3.OkHttpClient;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Regression tests for Bugs #5, #8, and #11 in LyricsSessionManager. */
public class LyricsSessionLifecycleBugFixesTest {
    private static final String TRACK_URI = "spotify:track:1111111111111111111111";

    private static SpotifyTrack track() {
        return new SpotifyTrack("Title", "Artist", "Album", TRACK_URI, 180_000L,
                null, 0L, null, 0L, false);
    }

    private static LyricsDocument validDoc(String source) {
        LyricsDocument doc = new LyricsDocument();
        doc.fetchSource = source;
        doc.provider = source;
        LyricsLine line = new LyricsLine();
        line.text = "Hello lyrics";
        doc.lines.add(line);
        return doc;
    }

    // Bug #5: poll must preserve loadingStage instead of overwriting with "".
    @Test
    public void pollSnapshotPreservesLoadingStage() throws Exception {
        FakeAndroidContext context = new FakeAndroidContext();
        LyricsSessionManager manager = new LyricsSessionManager(context, null, null, null, () -> 42_000L);
        setField(manager, "status", "loading");
        setField(manager, "loadingStage", "LRCLIB");

        LyricsSessionManager.Snapshot snapshot = manager.pollSnapshot(track(), true, 12_345L, 1.0d);
        assertEquals("LRCLIB", snapshot.loadingStage);
        assertEquals("loading", snapshot.status);
        assertEquals(42_000L, snapshot.sampledAtMs);
    }

    // Bug #8: empty result from one parallel source must not abort sibling sources still in flight.
    @Test
    public void parallelAutomaticFetchIgnoresEmptyResultUntilSiblingDeliversValidLyrics() {
        Map<CatalogSource.SourceId, NativeSpicyLyricsHook.LyricsResultCallback> launched = new HashMap<>();
        List<LyricsDocument> adopted = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        List<String> stages = new ArrayList<>();

        LyricsSessionManager.dispatchParallelAutomaticSources(
                Arrays.asList(CatalogSource.SourceId.LRCLIB, CatalogSource.SourceId.QQ),
                launched::put,
                new LyricsSessionManager.ParallelAutomaticSink() {
                    @Override public void onDocument(LyricsDocument document) { adopted.add(document); }
                    @Override public void onStage(String sourceName) { stages.add(sourceName); }
                    @Override public void onAllFailed(String error) { failures.add(error); }
                });

        assertEquals(2, launched.size());

        // Source 1 returns 200 OK with empty lines while Source 2 is still in flight.
        launched.get(CatalogSource.SourceId.LRCLIB).onSuccess(new LyricsDocument());
        assertTrue("must not fail while sibling source is still in flight", failures.isEmpty());
        assertTrue(adopted.isEmpty());

        // Source 2 delivers valid lyrics afterward.
        LyricsDocument qqDoc = validDoc("qq");
        launched.get(CatalogSource.SourceId.QQ).onSuccess(qqDoc);
        assertEquals(1, adopted.size());
        assertSame(qqDoc, adopted.get(0));
        assertTrue("must not report failure after sibling succeeded", failures.isEmpty());
    }

    @Test
    public void parallelAutomaticFetchReportsErrorWhenAllSourcesReturnEmptyOrFail() {
        Map<CatalogSource.SourceId, NativeSpicyLyricsHook.LyricsResultCallback> launched = new HashMap<>();
        List<String> failures = new ArrayList<>();

        LyricsSessionManager.dispatchParallelAutomaticSources(
                Arrays.asList(CatalogSource.SourceId.LRCLIB, CatalogSource.SourceId.QQ),
                launched::put,
                new LyricsSessionManager.ParallelAutomaticSink() {
                    @Override public void onDocument(LyricsDocument document) {}
                    @Override public void onStage(String sourceName) {}
                    @Override public void onAllFailed(String error) { failures.add(error); }
                });

        launched.get(CatalogSource.SourceId.LRCLIB).onSuccess(null);
        assertTrue(failures.isEmpty());
        // Duplicate error from same source must not double-decrement remaining.
        launched.get(CatalogSource.SourceId.LRCLIB).onError("duplicate");
        assertTrue(failures.isEmpty());

        launched.get(CatalogSource.SourceId.QQ).onSuccess(new LyricsDocument());
        assertEquals(Collections.singletonList("empty result"), failures);
    }

    @Test
    public void parallelAutomaticFetchWithEmptySourcesFailsImmediately() {
        List<String> failures = new ArrayList<>();
        LyricsSessionManager.dispatchParallelAutomaticSources(
                Collections.emptyList(),
                (source, cb) -> {},
                new LyricsSessionManager.ParallelAutomaticSink() {
                    @Override public void onDocument(LyricsDocument document) {}
                    @Override public void onStage(String sourceName) {}
                    @Override public void onAllFailed(String error) { failures.add(error); }
                });
        assertEquals(1, failures.size());
    }

    @Test
    public void localTriedFieldIsVolatileForCrossThreadVisibility() throws Exception {
        Field field = LyricsSessionManager.class.getDeclaredField("localTried");
        assertTrue("localTried is read on LYRICS_IO and written on main; must be volatile",
                Modifier.isVolatile(field.getModifiers()));
    }

    // Bug #11: requestLyrics must not call onSuccess(null) when cached Spicy.org doc just expired.
    @Test
    public void requestLyricsDoesNotDeliverNullForExpiredOrgDocument() throws Exception {
        FakeAndroidContext context = new FakeAndroidContext();
        LyricsDetectionSession detection = new LyricsDetectionSession(context, Runnable::run);
        LyricsSecondaryProcessor processor = new LyricsSecondaryProcessor(
                context, new OkHttpClient(), null, null, null, null, null, 1);
        LyricsSecondaryProcessingSession processing = new LyricsSecondaryProcessingSession(
                context, SpotifyPlusConfig.from(context), processor, 1, "test");
        LyricsSessionManager manager = new LyricsSessionManager(
                context, null, processing, detection, () -> 1_000L);
        SpotifyTrack t = track();
        LyricsSessionPolicy policy = (LyricsSessionPolicy) getField(manager, "policy");
        policy.adoptTrack(TRACK_URI);
        setField(manager, "track", t);

        LyricsDocument expiredOrg = validDoc("spicy_org");
        expiredOrg.spicyOrgFetchedAtMs = 1L; // past retention window -> publishedProjection returns null
        setField(manager, "document", expiredOrg);
        setField(manager, "status", "ready");
        // Keep reconcileSources() from spawning a background IO thread against a null test handler.
        setField(manager, "canonicalLoadingUri", TRACK_URI);

        AtomicInteger successCalls = new AtomicInteger();
        List<LyricsDocument> delivered = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        LyricsSessionManager.LyricsRequest req = manager.requestLyrics(t,
                new NativeSpicyLyricsHook.LyricsResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) {
                        successCalls.incrementAndGet();
                        delivered.add(document);
                    }

                    @Override public void onError(String error) {
                        errors.add(error);
                    }
                });
        try {
            assertEquals("must never deliver null projection to onSuccess", 0, successCalls.get());
            assertTrue(delivered.isEmpty());
            assertTrue(errors.isEmpty());
            List<?> requests = (List<?>) getField(manager, "requests");
            assertEquals("request must stay registered for replacement fetch", 1, requests.size());
            assertNull("expired org base should have been retired by maybeFetch",
                    getField(manager, "document"));
            assertEquals("loading", getField(manager, "status"));
            assertNotNull(req);
        } finally {
            req.close();
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
