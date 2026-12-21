package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Regression tests for Bug #7: ordered replay vs live delivery and synchronized fetchFuture attach. */
public class LyricsFetchCoordinatorOrderingTest {
    private static final String KEY = "abc|tokenGen=none";
    private final LyricsFetchCoordinator coordinator =
            new LyricsFetchCoordinator(new OkHttpClient(), () -> null, 0);
    private Map<String, Object> inFlight;
    private Object oldDiagnosticContext;

    private static final class EventRecorder implements NativeSpicyLyricsHook.LyricsResultCallback {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        @Override public void onSuccess(LyricsDocument document) {
            events.add("success:" + (document == null ? "null" : document.fetchSource));
        }

        @Override public void onStage(String sourceName) {
            events.add("stage:" + sourceName);
        }

        @Override public void onError(String error) {
            events.add("error:" + error);
        }
    }

    @Before
    @SuppressWarnings("unchecked")
    public void setUp() throws Exception {
        inFlight = (Map<String, Object>) field(LyricsFetchCoordinator.class, "inFlight").get(coordinator);
        oldDiagnosticContext = field(Diagnostics.class, "applicationContext").get(null);
        field(Diagnostics.class, "applicationContext").set(null, null);
    }

    @After
    public void tearDown() throws Exception {
        field(Diagnostics.class, "applicationContext").set(null, oldDiagnosticContext);
    }

    @Test
    public void joinedSubscriberNeverSeesStaleReplayAfterUpgradedSuccessLandsFirst() throws Exception {
        Object operation = createOperation(KEY, true);
        field(operation.getClass(), "latest").set(operation, doc("spicy_api_cache"));
        inFlight.put(KEY, operation);

        EventRecorder joined = new EventRecorder();
        // Join while preview doc is cached, before calling deliverReplay().
        LyricsFetchCoordinator.Subscriber subscriber =
                coordinator.subscribe(KEY, true, true, joined);
        assertTrue(subscriber.joined);

        // Worker thread completes with upgraded network document before joining thread replays.
        deliver(operation, "deliverSuccess", LyricsDocument.class, doc("spicy_api"));
        // Now joining thread calls deliverReplay() -> stale cache preview must be dropped.
        subscriber.deliverReplay();

        assertEquals(Collections.singletonList("success:spicy_api"), joined.events);
    }

    @Test
    public void joinedSubscriberNeverSeesStaleReplayOrStageAfterTerminalError() throws Exception {
        Object operation = createOperation(KEY, true);
        field(operation.getClass(), "latest").set(operation, doc("spicy_api_cache"));
        inFlight.put(KEY, operation);

        EventRecorder joinedDoc = new EventRecorder();
        LyricsFetchCoordinator.Subscriber docSub =
                coordinator.subscribe(KEY, true, true, joinedDoc);

        // Also test stage replay suppression on terminal error.
        Object stageOp = createOperation(KEY + "|stage", false);
        field(stageOp.getClass(), "latestStage").set(stageOp, "Apple Music");
        inFlight.put(KEY + "|stage", stageOp);
        EventRecorder joinedStage = new EventRecorder();
        LyricsFetchCoordinator.Subscriber stageSub =
                coordinator.subscribe(KEY + "|stage", false, true, joinedStage);

        deliver(operation, "deliverError", String.class, "network timeout");
        deliver(stageOp, "deliverError", String.class, "no lyrics");

        docSub.deliverReplay();
        stageSub.deliverReplay();

        assertEquals(Collections.singletonList("error:network timeout"), joinedDoc.events);
        assertEquals(Collections.singletonList("error:no lyrics"), joinedStage.events);
    }

    @Test
    public void concurrentReplayAndLiveUpgradeSerializeInStrictOrder() throws Exception {
        Object operation = createOperation(KEY, true);
        field(operation.getClass(), "latest").set(operation, doc("spicy_api_cache"));
        inFlight.put(KEY, operation);

        CountDownLatch inReplay = new CountDownLatch(1);
        CountDownLatch releaseReplay = new CountDownLatch(1);
        AtomicInteger concurrentCallbacks = new AtomicInteger();
        AtomicBoolean sawConcurrency = new AtomicBoolean(false);
        List<String> order = Collections.synchronizedList(new ArrayList<>());

        NativeSpicyLyricsHook.LyricsResultCallback joiningCallback =
                new NativeSpicyLyricsHook.LyricsResultCallback() {
                    @Override public void onSuccess(LyricsDocument document) {
                        if (concurrentCallbacks.incrementAndGet() > 1) sawConcurrency.set(true);
                        try {
                            order.add(document.fetchSource);
                            if ("spicy_api_cache".equals(document.fetchSource)) {
                                inReplay.countDown();
                                assertTrue(releaseReplay.await(5L, TimeUnit.SECONDS));
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            concurrentCallbacks.decrementAndGet();
                        }
                    }

                    @Override public void onError(String error) {
                        order.add("error:" + error);
                    }
                };

        LyricsFetchCoordinator.Subscriber subscriber =
                coordinator.subscribe(KEY, true, true, joiningCallback);

        Thread joinThread = new Thread(subscriber::deliverReplay);
        joinThread.start();
        assertTrue("replay did not start", inReplay.await(5L, TimeUnit.SECONDS));

        // While joinThread is inside onSuccess(spicy_api_cache), worker delivers upgraded doc.
        Thread workerThread = new Thread(() -> {
            try {
                deliver(operation, "deliverSuccess", LyricsDocument.class, doc("spicy_api"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        workerThread.start();
        // Worker should enqueue without blocking on replay, then joinThread drains upgraded doc.
        workerThread.join(5_000L);
        assertFalse("worker thread should not deadlock waiting on subscriber", workerThread.isAlive());

        releaseReplay.countDown();
        joinThread.join(5_000L);
        assertFalse(joinThread.isAlive());

        assertFalse("callbacks must never run concurrently on one subscriber", sawConcurrency.get());
        assertEquals(java.util.Arrays.asList("spicy_api_cache", "spicy_api"), order);
    }

    @Test
    public void attachFetchFutureCancelsImmediatelyWhenAlreadyInvalidatedAndIsVolatile() throws Exception {
        Class<?> inFlightClass = Class.forName(
                "com.eza.spicyex.hooks.LyricsFetchCoordinator$InFlightFetch");
        Field futureField = inFlightClass.getDeclaredField("fetchFuture");
        assertTrue("fetchFuture must be volatile", Modifier.isVolatile(futureField.getModifiers()));

        Object operation = createOperation(KEY, false);
        inFlight.put(KEY, operation);
        coordinator.invalidate(new SpotifyTrack("T", "A", "Al", "spotify:track:abc", 0L,
                null, 0L, null, 0L, false));

        FutureTask<Void> future = new FutureTask<>(() -> null);
        Method attach = LyricsFetchCoordinator.class.getDeclaredMethod(
                "attachFetchFuture", inFlightClass, java.util.concurrent.Future.class);
        attach.setAccessible(true);
        attach.invoke(coordinator, operation, future);

        assertTrue("future attached after invalidate must be cancelled immediately",
                future.isCancelled());
    }

    private Object createOperation(String key, boolean upgradeExpected) throws Exception {
        Class<?> type = Class.forName("com.eza.spicyex.hooks.LyricsFetchCoordinator$InFlightFetch");
        Constructor<?> ctor = type.getDeclaredConstructor(String.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(key, upgradeExpected);
    }

    private void deliver(Object operation, String methodName, Class<?> argType, Object arg)
            throws Exception {
        Method method = LyricsFetchCoordinator.class.getDeclaredMethod(
                methodName, operation.getClass(), argType);
        method.setAccessible(true);
        method.invoke(coordinator, operation, arg);
    }

    private static LyricsDocument doc(String source) {
        LyricsDocument d = new LyricsDocument();
        d.fetchSource = source;
        LyricsLine line = new LyricsLine();
        line.text = "line";
        d.lines.add(line);
        return d;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
