package com.eza.spicyex.lyrics.providers;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.catalog.AcquisitionScope;
import com.eza.spicyex.lyrics.catalog.ProviderFailure;

import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Delayed;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies delayed retries in {@link LyricsRepository} and {@link QqMusicAdapter} never swallow
 * runtime failures into discarded {@link ScheduledFuture}s or hang when the scheduler rejects.
 */
public class LyricsRepositoryScheduleRetryTest {
    private static final SpotifyTrack TRACK = new SpotifyTrack(
            "Song", "Artist", "Album", "spotify:track:1234567890123456789012",
            0, "", 0, null, 180000, false);

    @Test
    public void nativeRetryExceptionDeliversTerminalErrorInsteadOfHanging() {
        ImmediateScheduledExecutor scheduler = new ImmediateScheduledExecutor(false);
        AtomicInteger calls = new AtomicInteger();
        LyricsRepository.NativeLyricsProvider throwingOnScheduledRetry = track -> {
            calls.incrementAndGet();
            if (scheduler.scheduledCount.get() == 0) return null;
            throw new RuntimeException("native retry exploded");
        };
        LyricsRepository repo = new LyricsRepository(
                new OkHttpClient(), new LyricsParser(null), throwingOnScheduledRetry, scheduler);

        AtomicInteger errors = new AtomicInteger();
        AtomicReference<String> errorText = new AtomicReference<>();
        repo.fetchLyrics(null, TRACK, 1, false, "", 0, null,
                new AcquisitionScope(Collections.singletonList(SourceId.SPOTIFY_NATIVE), false),
                new LyricsRepository.ResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) {
                        throw new AssertionError("unexpected success");
                    }

                    @Override public void onError(String error) {
                        errors.incrementAndGet();
                        errorText.set(error);
                    }
                });

        assertEquals(1, scheduler.scheduledCount.get());
        assertTrue(calls.get() >= 2);
        assertEquals(1, errors.get());
        assertTrue(errorText.get() != null && errorText.get().contains("native retry exploded"));
    }

    @Test
    public void nativeRetryRejectedOrNullSchedulerDeliversTerminalError() {
        for (ScheduledExecutorService scheduler : new ScheduledExecutorService[]{
                null, new ImmediateScheduledExecutor(true)}) {
            LyricsRepository repo = new LyricsRepository(
                    new OkHttpClient(), new LyricsParser(null), track -> null, scheduler);
            AtomicInteger errors = new AtomicInteger();
            repo.fetchLyrics(null, TRACK, 1, false, "", 0, null,
                    new AcquisitionScope(Collections.singletonList(SourceId.SPOTIFY_NATIVE), false),
                    new LyricsRepository.ResultCallback() {
                        @Override public void onSuccess(LyricsDocument document) {
                            throw new AssertionError("unexpected success");
                        }

                        @Override public void onError(String error) {
                            errors.incrementAndGet();
                        }
                    });
            assertEquals("scheduler=" + scheduler + " must still deliver terminal error",
                    1, errors.get());
        }
    }

    @Test
    public void qqSearchRetryExceptionDeliversFailureInsteadOfHanging() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    if (calls.incrementAndGet() == 1) {
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(ResponseBody.create(
                                        "{\"music.search.SearchCgiService\":{\"code\":-1}}",
                                        MediaType.parse("application/json")))
                                .build();
                    }
                    throw new RuntimeException("qq retry exploded");
                })
                .build();
        QqMusicAdapter adapter = new QqMusicAdapter(
                client, new LyricsParser(null), new ImmediateScheduledExecutor(false));

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ProviderFailure> failure = new AtomicReference<>();
        adapter.fetch(null, TRACK, 1, new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) {
                done.countDown();
            }

            @Override public void onError(String error) {
                done.countDown();
            }

            @Override public void onFailure(ProviderFailure f) {
                failure.set(f);
                done.countDown();
            }
        });

        assertTrue("QQ retry must settle instead of hanging", done.await(5, TimeUnit.SECONDS));
        assertNotNull(failure.get());
    }

    @Test
    public void qqSearchRetryRejectedSchedulerDeliversFailure() throws Exception {
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ResponseBody.create(
                                "{\"music.search.SearchCgiService\":{\"code\":-1}}",
                                MediaType.parse("application/json")))
                        .build())
                .build();
        QqMusicAdapter adapter = new QqMusicAdapter(
                client, new LyricsParser(null), new ImmediateScheduledExecutor(true));

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ProviderFailure> failure = new AtomicReference<>();
        adapter.fetch(null, TRACK, 1, new LyricsRepository.ResultCallback() {
            @Override public void onSuccess(LyricsDocument document) {
                done.countDown();
            }

            @Override public void onError(String error) {
                done.countDown();
            }

            @Override public void onFailure(ProviderFailure f) {
                failure.set(f);
                done.countDown();
            }
        });

        assertTrue("QQ rejected retry must fail cleanly", done.await(5, TimeUnit.SECONDS));
        assertNotNull(failure.get());
    }

    private static final class ImmediateScheduledExecutor extends AbstractExecutorService
            implements ScheduledExecutorService {
        private final boolean reject;
        final AtomicInteger scheduledCount = new AtomicInteger();

        ImmediateScheduledExecutor(boolean reject) {
            this.reject = reject;
        }

        @Override public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            if (reject) throw new RejectedExecutionException("shutdown");
            scheduledCount.incrementAndGet();
            try {
                command.run();
            } catch (Throwable swallowedLikeRealScheduledFuture) {
                // Real ScheduledThreadPoolExecutor captures exceptions inside the ScheduledFuture.
            }
            return new CompletedScheduledFuture();
        }

        @Override public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay,
                                                                long period, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay,
                                                                   long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override public void shutdown() {}
        @Override public List<Runnable> shutdownNow() { return Collections.emptyList(); }
        @Override public boolean isShutdown() { return reject; }
        @Override public boolean isTerminated() { return reject; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
        @Override public void execute(Runnable command) { schedule(command, 0, TimeUnit.MILLISECONDS); }
    }

    private static final class CompletedScheduledFuture implements ScheduledFuture<Object> {
        @Override public long getDelay(TimeUnit unit) { return 0; }
        @Override public int compareTo(Delayed o) { return 0; }
        @Override public boolean cancel(boolean mayInterruptIfRunning) { return false; }
        @Override public boolean isCancelled() { return false; }
        @Override public boolean isDone() { return true; }
        @Override public Object get() { return null; }
        @Override public Object get(long timeout, TimeUnit unit) { return null; }
    }
}
