package com.eza.spicyex.lyrics.providers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.catalog.AcquisitionPlanner;
import com.eza.spicyex.lyrics.catalog.AcquisitionScope;
import com.eza.spicyex.lyrics.catalog.CatalogPolicy;
import com.eza.spicyex.lyrics.catalog.CatalogState;
import com.eza.spicyex.lyrics.catalog.LyricsSourcePreferences;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Verifies automatic Apple Music catalog fetches pass through {@link SpicyCircuitBreaker},
 * while explicit user probes remain permitted and recover the breaker on success.
 */
public final class LyricsRepositoryAppleBreakerTest {

    private static final SpotifyTrack TRACK_A = new SpotifyTrack(
            "Song A", "Artist", "Album", "spotify:track:appleBreakerA", 0, "", 0, null, 180000, false);
    private static final SpotifyTrack TRACK_B = new SpotifyTrack(
            "Song B", "Artist", "Album", "spotify:track:appleBreakerB", 0, "", 0, null, 180000, false);

    private static final class MemoryStore implements SpicyCircuitBreaker.Store {
        long[] state = new long[4];
        @Override public long[] load() { return state.clone(); }
        @Override public void save(long until, int rung, long trip, long probe) {
            state = new long[]{until, rung, trip, probe};
        }
    }

    private static LyricsDocument sampleDoc(String trackId) {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackId;
        doc.type = "Line";
        LyricsLine line = new LyricsLine();
        line.startMs = 1000L;
        line.endMs = 4000L;
        line.text = "hello world";
        doc.lines.add(line);
        return doc;
    }

    private static LyricsRepository.Parser stubParser() {
        return new LyricsRepository.Parser() {
            @Override public LyricsDocument parseSpicyLyrics(Context context, SpotifyTrack track,
                                                             String raw, boolean fromCache) {
                return sampleDoc(track.uri);
            }
            @Override public LyricsDocument parseLrclibLyrics(Context context, SpotifyTrack track, String body) {
                return new LyricsDocument();
            }
            @Override public LyricsDocument parseAmllTtml(Context context, SpotifyTrack track, String ttml) {
                return new LyricsDocument();
            }
            @Override public LyricsDocument parseNeteaseLyrics(Context context, SpotifyTrack track, String body) {
                return new LyricsDocument();
            }
            @Override public LyricsDocument parseNeteaseWordLyrics(Context context, SpotifyTrack track, String body) {
                return new LyricsDocument();
            }
            @Override public LyricsDocument parseQqMusicLyrics(Context context, SpotifyTrack track, String body) {
                return new LyricsDocument();
            }
            @Override public LyricsDocument parseQqWordLyrics(Context context, SpotifyTrack track, String rawResponse) {
                return new LyricsDocument();
            }
        };
    }

    private static OkHttpClient fakeHttp(AtomicInteger wireCalls, AtomicInteger statusCode) {
        return new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    wireCalls.incrementAndGet();
                    int code = statusCode.get();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message(code == 200 ? "OK" : "Unavailable")
                            .body(ResponseBody.create("{\"ok\":true}", MediaType.get("application/json")))
                            .build();
                })
                .build();
    }

    @Test
    public void openBreakerSuppressesAutomaticAppleAndReleasesOrderedFallback() throws Exception {
        long now = 10_000_000L;
        SpicyCircuitBreaker breaker = new SpicyCircuitBreaker(new MemoryStore(), () -> now, () -> 0.5);
        breaker.failure(breaker.acquire(false), null);
        breaker.failure(breaker.acquire(false), null);

        AtomicInteger wireCalls = new AtomicInteger();
        AtomicInteger nativeCalls = new AtomicInteger();
        LyricsDocument nativeDoc = sampleDoc(TRACK_A.uri);
        LyricsRepository.NativeLyricsProvider nativeProvider = new LyricsRepository.NativeLyricsProvider() {
            @Override public LyricsDocument getNativeLyricsDocument(SpotifyTrack track) {
                return nativeDoc;
            }
            @Override public void requestNativeLyrics(SpotifyTrack track, RequestCallback callback) {
                nativeCalls.incrementAndGet();
                callback.onResult(nativeDoc, null);
            }
        };

        LyricsRepository repo = new LyricsRepository(
                fakeHttp(wireCalls, new AtomicInteger(200)), stubParser(), nativeProvider,
                null, () -> false, breaker);

        // 1. Planner automatic single-source plan for APPLE sends zero wire calls when open.
        CatalogPolicy policy = new CatalogPolicy(
                Arrays.asList(SourceId.APPLE, SourceId.SPOTIFY_NATIVE), false);
        AcquisitionPlanner.Plan plan = AcquisitionPlanner.plan(
                CatalogState.empty("appleBreakerA"), policy, null, now, true);
        assertEquals(AcquisitionPlanner.Action.FETCH, plan.action);
        assertEquals(Collections.singletonList(SourceId.APPLE), plan.scope.sources);

        CountDownLatch autoLatch = new CountDownLatch(1);
        AtomicReference<String> autoError = new AtomicReference<>();
        repo.fetchLyrics(null, TRACK_A, 1, false, "", 0, null, plan.scope, new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) { autoLatch.countDown(); }
            @Override public void onError(String error) {
                autoError.set(error);
                autoLatch.countDown();
            }
        });
        assertTrue(autoLatch.await(5, TimeUnit.SECONDS));
        assertEquals("open breaker must suppress automatic Apple wire calls", 0, wireCalls.get());
        assertEquals("No lyric source in order produced lyrics", autoError.get());

        // 2. Ordered multi-source walk continues to the next source when Apple is suppressed.
        AcquisitionScope ordered = new AcquisitionScope(
                Arrays.asList(SourceId.APPLE, SourceId.SPOTIFY_NATIVE), true, false);
        CountDownLatch fallbackLatch = new CountDownLatch(1);
        AtomicReference<LyricsDocument> fallbackDoc = new AtomicReference<>();
        repo.fetchLyrics(null, TRACK_A, 2, false, "", 0, null, ordered, new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) {
                fallbackDoc.set(document);
                fallbackLatch.countDown();
            }
            @Override public void onError(String error) { fallbackLatch.countDown(); }
        });
        assertTrue(fallbackLatch.await(5, TimeUnit.SECONDS));
        assertEquals(0, wireCalls.get());
        assertEquals(1, nativeCalls.get());
        assertNotNull(fallbackDoc.get());
    }

    @Test
    public void automaticFailuresTripBreakerAndExplicitProbeRecoversIt() throws Exception {
        long now = 20_000_000L;
        SpicyCircuitBreaker breaker = new SpicyCircuitBreaker(new MemoryStore(), () -> now, () -> 0.5);
        AtomicInteger wireCalls = new AtomicInteger();
        AtomicInteger statusCode = new AtomicInteger(503);
        LyricsRepository repo = new LyricsRepository(
                fakeHttp(wireCalls, statusCode), stubParser(), track -> null, null, () -> false, breaker);

        AcquisitionScope appleOnly = new AcquisitionScope(
                Collections.singletonList(SourceId.APPLE), true, false);

        // Two automatic 503 responses trip the breaker.
        for (int i = 0; i < 2; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            repo.fetchLyrics(null, i == 0 ? TRACK_A : TRACK_B, i + 1, false, "", 0, null, appleOnly,
                    new LyricsRepository.ResultCallback() {
                        @Override public void onSuccess(LyricsDocument document) { latch.countDown(); }
                        @Override public void onError(String error) { latch.countDown(); }
                    });
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        }
        assertEquals(2, wireCalls.get());

        // Next automatic track is suppressed with zero wire calls.
        CountDownLatch blockedLatch = new CountDownLatch(1);
        repo.fetchLyrics(null, TRACK_A, 3, false, "", 0, null, appleOnly,
                new LyricsRepository.ResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) { blockedLatch.countDown(); }
                    @Override public void onError(String error) { blockedLatch.countDown(); }
                });
        assertTrue(blockedLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, wireCalls.get());

        // Explicit picker probe is allowed through and closes the breaker on success.
        statusCode.set(200);
        CountDownLatch probeLatch = new CountDownLatch(1);
        AtomicReference<LyricsDocument> probeDoc = new AtomicReference<>();
        repo.fetchSource(null, TRACK_A, 4, LyricsSourcePreferences.Source.APPLE_MUSIC, false,
                new LyricsRepository.ResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) {
                        probeDoc.set(document);
                        probeLatch.countDown();
                    }
                    @Override public void onError(String error) { probeLatch.countDown(); }
                });
        assertTrue(probeLatch.await(5, TimeUnit.SECONDS));
        assertEquals(3, wireCalls.get());
        assertNotNull(probeDoc.get());

        // Subsequent automatic fetch succeeds now that the breaker is closed.
        CountDownLatch resumedLatch = new CountDownLatch(1);
        AtomicReference<LyricsDocument> resumedDoc = new AtomicReference<>();
        repo.fetchLyrics(null, TRACK_B, 5, false, "", 0, null, appleOnly,
                new LyricsRepository.ResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) {
                        resumedDoc.set(document);
                        resumedLatch.countDown();
                    }
                    @Override public void onError(String error) { resumedLatch.countDown(); }
                });
        assertTrue(resumedLatch.await(5, TimeUnit.SECONDS));
        assertEquals(4, wireCalls.get());
        assertNotNull(resumedDoc.get());
    }
}
