package com.eza.spicyex.hooks;

import static org.junit.Assert.*;

import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.xposed.platform.XpHooks;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Runs the installed response callbacks against real OkHttp bodies and request pairing. */
public class NativeLyricsNetworkHookTest {
    private static final String TRACK_A = "aaaaaaaaaaaaaaaaaaaaaa";
    private static final String TRACK_B = "bbbbbbbbbbbbbbbbbbbbbb";
    private final Map<String, XposedInterface.Hooker> hooks = new HashMap<>();
    private final Map<String, Method> methods = new HashMap<>();
    private final List<ResponseBody> bodies = new ArrayList<>();
    private final AtomicReference<String> capturedTrack = new AtomicReference<>();
    private NativeLyricsSource source;

    @Before public void install() {
        XpHooks.unhookAll();
        XpHooks.attach((XposedInterface) proxy(XposedInterface.class, (p, m, args) -> {
            if (!"hook".equals(m.getName())) throw new AssertionError(m);
            Method executable = (Method) args[0];
            return proxy(XposedInterface.HookBuilder.class, (builder, operation, values) -> {
                if ("intercept".equals(operation.getName())) {
                    if (executable.getDeclaringClass() == ResponseBody.class) {
                        hooks.put(executable.getName(), (XposedInterface.Hooker) values[0]);
                        methods.put(executable.getName(), executable);
                    }
                    return proxy(XposedInterface.HookHandle.class, (handle, action, ignored) -> null);
                }
                return builder;
            });
        }));
        source = new NativeLyricsSource(null, null);
        source.addNativeListener((id, document) -> capturedTrack.set(id));
        NativeLyricsNetworkHook.install(getClass().getClassLoader(), source, null);
    }

    @After public void cleanup() throws Exception {
        for (ResponseBody body : bodies) {
            pending().remove(body);
            body.close();
        }
        XpHooks.unhookAll();
        XpHooks.attach(null);
        NativeLyricsNetworkHook.bind(null);
    }

    @Test public void closingAnUnreadBodyReleasesOnlyItsOwnPairing() throws Throwable {
        ResponseBody first = pairedBody(TRACK_A);
        ResponseBody second = pairedBody(TRACK_B);
        call("close", first, null);
        assertFalse(pending().containsKey(first));
        assertEquals(TRACK_B, pending().get(second));
        assertNull(capturedTrack.get());
        call("close", first, null);
        assertEquals(TRACK_B, pending().get(second));
    }

    @Test public void readingStillCapturesTheRequestTrackAndConsumesItsPairing() throws Throwable {
        ResponseBody body = pairedBody(TRACK_A);
        assertTrue(((String) call("string", body, null)).contains("Hello"));
        assertEquals(TRACK_A, capturedTrack.get());
        assertFalse(pending().containsKey(body));
        call("close", body, null);
        assertEquals(TRACK_A, capturedTrack.get());
    }

    @Test public void failedCloseStillReleasesPairingAndPreservesTheHostError() throws Throwable {
        ResponseBody body = pairedBody(TRACK_A);
        IllegalStateException error = new IllegalStateException("fixture close failure");
        try {
            call("close", body, error);
            fail("host error must escape");
        } catch (IllegalStateException actual) {
            assertSame(error, actual);
        }
        assertFalse(pending().containsKey(body));
        assertNull(capturedTrack.get());
    }

    @Test public void bytesHookCapturesPairedJsonAndIgnoresBinaryPayloads() throws Throwable {
        ResponseBody binary = ResponseBody.create(MediaType.get("application/octet-stream"),
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                        1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                        17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});
        bodies.add(binary);
        assertEquals(40, ((byte[]) call("bytes", binary, null)).length);
        assertNull(capturedTrack.get());

        ResponseBody paired = pairedBody(TRACK_B);
        assertTrue(((byte[]) call("bytes", paired, null)).length > 32);
        assertEquals(TRACK_B, capturedTrack.get());
        assertFalse(pending().containsKey(paired));
    }

    @Test public void unpairedEmbeddedTrackLyricsJsonStillCaptures() throws Throwable {
        ResponseBody body = ResponseBody.create(MediaType.get("application/json"),
                "{\"track\":\"spotify:track:" + TRACK_A
                        + "\",\"lines\":[{\"words\":\"Hello world\",\"startTimeInMs\":1000}]}");
        bodies.add(body);
        assertTrue(((String) call("string", body, null)).contains("Hello world"));
        assertEquals(TRACK_A, capturedTrack.get());
    }

    public static final class AltRequest {
        private final String u;
        AltRequest(String u) { this.u = u; }
        public String url() { return u; }
    }

    public static final class AltResponse {
        private final Object b;
        AltResponse(Object b) { this.b = b; }
        public Object body() { return b; }
    }

    @Test public void concurrentMixedTrafficLeavesPendingEmptyAndCapturesAllLyrics() throws Throwable {
        final java.util.concurrent.atomic.AtomicInteger totalCaptured =
                new java.util.concurrent.atomic.AtomicInteger();
        source.addNativeListener((id, doc) -> totalCaptured.incrementAndGet());
        final Method pairing = NativeLyricsNetworkHook.class.getDeclaredMethod(
                "pairRequestWithBody", Object[].class, Object.class, NativeLyricsSource.class);
        pairing.setAccessible(true);
        final Request artReq = new Request.Builder()
                .url("https://i.scdn.co/image/ab67616d0000b273abcdef0123456789").build();
        final Request apiReq = new Request.Builder()
                .url("https://api-partner.spotify.com/pathfinder/v1/query?op=getTrack").build();
        final Request lyricsReq = new Request.Builder()
                .url("https://spclient.wg.spotify.com/color-lyrics/v2/track/" + TRACK_A).build();
        final byte[] binBytes = new byte[128];
        binBytes[0] = (byte) 0x89;
        final String apiJson = "{\"items\":[{\"id\":\"x\",\"name\":\"Not lyrics at all\",\"duration_ms\":200000}]}";
        final String lyricsJson = "{\"lines\":[{\"words\":\"Hello world\",\"startTimeInMs\":1000}]}";

        int threads = 4;
        int iters = 50;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int tid = t;
            futures.add(pool.submit(() -> {
                try {
                    for (int i = 0; i < iters; i++) {
                        ResponseBody binBody = ResponseBody.create(MediaType.get("application/octet-stream"), binBytes);
                        Response binResp = new Response.Builder().request(artReq).protocol(Protocol.HTTP_1_1)
                                .code(200).message("OK").body(binBody).build();
                        pairing.invoke(null, new Object[]{artReq}, binResp, source);
                        call("bytes", binBody, null);
                        call("close", binBody, null);

                        ResponseBody jsonBody = ResponseBody.create(MediaType.get("application/json"), apiJson);
                        AltRequest altApi = new AltRequest("https://api-partner.spotify.com/pathfinder/v1/query");
                        pairing.invoke(null, new Object[]{altApi}, new AltResponse(jsonBody), source);
                        call("string", jsonBody, null);
                        call("close", jsonBody, null);

                        if (i % 10 == 0) {
                            ResponseBody lBody = ResponseBody.create(MediaType.get("application/json"), lyricsJson);
                            if ((tid & 1) == 0) {
                                Response lResp = new Response.Builder().request(lyricsReq)
                                        .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(lBody).build();
                                pairing.invoke(null, new Object[]{lyricsReq}, lResp, source);
                            } else {
                                AltRequest altLyrics = new AltRequest(
                                        "https://spclient.wg.spotify.com/lyrics/v3/track/" + TRACK_B);
                                pairing.invoke(null, new Object[]{altLyrics}, new AltResponse(lBody), source);
                            }
                            call("string", lBody, null);
                            call("close", lBody, null);
                        }
                    }
                } catch (Throwable failure) {
                    throw new RuntimeException(failure);
                }
            }));
        }
        pool.shutdown();
        for (java.util.concurrent.Future<?> f : futures) f.get();
        assertEquals(threads * (iters / 10), totalCaptured.get());
        assertTrue("PENDING must be empty after traffic", pending().isEmpty());
    }

    @Test public void unclosedPairedBodiesStayBoundedAndPreserveIdentitySemantics() throws Throwable {
        List<ResponseBody> leaked = new ArrayList<>();
        for (int i = 0; i < 180; i++) {
            ResponseBody body = pairedBody(TRACK_A);
            leaked.add(body);
        }
        assertTrue("PENDING size must be capped at 128, got " + pending().size(), pending().size() <= 128);
        assertFalse("oldest unclosed body must have been evicted", pending().containsKey(leaked.get(0)));
        assertEquals(TRACK_A, pending().get(leaked.get(leaked.size() - 1)));

        // Distinct instances that are equal by equals() must stay distinct by identity.
        String k1 = new String("same-value");
        String k2 = new String("same-value");
        pending().put(k1, TRACK_A);
        pending().put(k2, TRACK_B);
        try {
            assertEquals(TRACK_A, pending().get(k1));
            assertEquals(TRACK_B, pending().get(k2));
        } finally {
            pending().remove(k1);
            pending().remove(k2);
        }
    }

    private ResponseBody pairedBody(String id) throws Exception {
        ResponseBody body = ResponseBody.create(MediaType.get("application/json"),
                "{\"lines\":[{\"words\":\"Hello\",\"startTimeInMs\":1000}]}");
        bodies.add(body);
        Request request = new Request.Builder().url(
                "https://example.test/color-lyrics/v2/track/" + id).build();
        Response response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build();
        Method pairing = NativeLyricsNetworkHook.class.getDeclaredMethod("pairRequestWithBody",
                Object[].class, Object.class, NativeLyricsSource.class);
        pairing.setAccessible(true);
        pairing.invoke(null, new Object[]{request}, response, source);
        assertEquals(id, pending().get(body));
        return body;
    }

    private Object call(String name, ResponseBody body, Throwable error) throws Throwable {
        XposedInterface.Hooker hook = hooks.get(name);
        assertNotNull("response hook must be installed: " + name, hook);
        Method executable = methods.get(name);
        return hook.intercept((XposedInterface.Chain) proxy(XposedInterface.Chain.class,
                (p, operation, args) -> {
                    switch (operation.getName()) {
                        case "getExecutable": return executable;
                        case "getThisObject": return body;
                        case "getArgs": return Collections.emptyList();
                        case "proceed":
                            if (error != null) throw error;
                            try { return executable.invoke(body); }
                            catch (InvocationTargetException failure) { throw failure.getCause(); }
                        default: throw new AssertionError(operation);
                    }
                }));
    }

    private Object proxy(Class<?> type, InvocationHandler handler) {
        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, handler);
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, String> pending() throws Exception {
        Field field = NativeLyricsNetworkHook.class.getDeclaredField("PENDING");
        field.setAccessible(true);
        return (Map<Object, String>) field.get(null);
    }
}
