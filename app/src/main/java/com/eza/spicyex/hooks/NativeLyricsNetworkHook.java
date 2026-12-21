package com.eza.spicyex.hooks;

import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.xposed.platform.XpHooks;
import com.eza.spicyex.xposed.platform.XpLog;
import com.eza.spicyex.xposed.platform.XpReflect;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Captures Spotify's own color-lyrics response as it leaves the HTTP stack.
 *
 * <p>Neither the offline table nor the in-memory model carry the payload on current Spotify
 * builds: {@code lyrics_db} stays empty because lyrics are served live. The one place the
 * document always exists is the response body. Pairing is done by identity — the
 * interceptor chain hands back the response whose {@code body()} is the very object the
 * caller later reads, so the request URL and the body string meet on the same instance.
 *
 * <p>The body is never consumed here: the hook runs after OkHttp has already produced the
 * string, so Spotify reads its own copy exactly as before.
 */
final class NativeLyricsNetworkHook {
    private static final String TAG = "[SpotifyPlusNativeLyricsNet]";
    private static final Object[] NO_ARGS = new Object[0];

    private static final int MAX_PENDING = 128;

    /**
     * Response body instance to the track whose color-lyrics request produced it.
     * Weak-identity keys plus a bounded cap prevent abandoned/subclass-closed bodies from leaking.
     */
    private static final Map<Object, String> PENDING = new BoundedWeakIdentityMap<>(MAX_PENDING);
    /** Lock-free fast-path counter mirroring PENDING.size() under PENDING's monitor. */
    private static volatile int pendingCount;

    private static final class BoundedWeakIdentityMap<V> extends AbstractMap<Object, V> {
        private final int maxEntries;
        private final ReferenceQueue<Object> queue = new ReferenceQueue<>();
        private final LinkedHashMap<WeakIdentityKey, V> backing;

        BoundedWeakIdentityMap(int maxEntries) {
            this.maxEntries = maxEntries;
            this.backing = new LinkedHashMap<WeakIdentityKey, V>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<WeakIdentityKey, V> eldest) {
                    return size() > BoundedWeakIdentityMap.this.maxEntries;
                }
            };
        }

        private void expungeStale() {
            Reference<?> ref;
            while ((ref = queue.poll()) != null) {
                backing.remove(ref);
            }
        }

        @Override
        public synchronized V put(Object key, V value) {
            expungeStale();
            if (key == null) return null;
            return backing.put(new WeakIdentityKey(key, queue), value);
        }

        @Override
        public synchronized V get(Object key) {
            expungeStale();
            if (key == null || backing.isEmpty()) return null;
            return backing.get(new WeakIdentityKey(key, null));
        }

        @Override
        public synchronized boolean containsKey(Object key) {
            expungeStale();
            if (key == null || backing.isEmpty()) return false;
            return backing.containsKey(new WeakIdentityKey(key, null));
        }

        @Override
        public synchronized V remove(Object key) {
            expungeStale();
            if (key == null || backing.isEmpty()) return null;
            return backing.remove(new WeakIdentityKey(key, null));
        }

        @Override
        public synchronized int size() {
            expungeStale();
            return backing.size();
        }

        @Override
        public synchronized boolean isEmpty() {
            expungeStale();
            return backing.isEmpty();
        }

        @Override
        public synchronized void clear() {
            backing.clear();
            while (queue.poll() != null) {
                // Drain stale references.
            }
        }

        @Override
        public Set<Entry<Object, V>> entrySet() {
            throw new UnsupportedOperationException();
        }

        private static final class WeakIdentityKey extends WeakReference<Object> {
            final int hash;

            WeakIdentityKey(Object referent, ReferenceQueue<Object> queue) {
                super(referent, queue);
                this.hash = System.identityHashCode(referent);
            }

            @Override
            public int hashCode() {
                return hash;
            }

            @Override
            public boolean equals(Object obj) {
                if (this == obj) return true;
                if (obj instanceof WeakIdentityKey) {
                    Object referent = get();
                    return referent != null && referent == ((WeakIdentityKey) obj).get();
                }
                return false;
            }
        }
    }

    private static final class MethodCache {
        final Class<?> owner;
        final Method method;

        MethodCache(Class<?> owner, Method method) {
            this.owner = owner;
            this.method = method;
        }
    }

    private NativeLyricsNetworkHook() {
    }

    static void install(ClassLoader classLoader, NativeLyricsSource source,
                        NativeLyricsCaptureHook.TrackProvider trackProvider) {
        if (source == null) {
            XpLog.log(TAG + " install skipped: no native lyrics source");
            return;
        }
        if (classLoader == null) {
            XpLog.log(TAG + " install skipped: no Spotify class loader");
            return;
        }
        bind(source);
        hint = trackProvider;
        try {
            hookRequestPairing(classLoader, source);
            hookResponseBody(classLoader, source);
        } catch (Throwable t) {
            XpLog.log(TAG + " install failed: " + t);
        }
    }

    /**
     * Pairs each in-flight color-lyrics request with the response body it produced. Any
     * interceptor layer works; OkHttp's own chain is the reliable one.
     */
    private static void hookRequestPairing(ClassLoader classLoader, NativeLyricsSource source) {
        int hooked = 0;
        for (String className : new String[]{
                "okhttp3.internal.http.RealInterceptorChain",
                "okhttp3.internal.connection.RealInterceptorChain",
                "okhttp3.RealCall",
                "okhttp3.internal.connection.RealCall",
                "com.spotify.okhttp.OkHttpInterceptorChain",
                "com.spotify.okhttp.RealInterceptorChain"}) {
            try {
                Class<?> chain = XpReflect.findClassIfExists(className, classLoader);
                if (chain == null) continue;
                for (Method method : chain.getDeclaredMethods()) {
                    String name = method.getName();
                    if (!"proceed".equals(name) && !"intercept".equals(name)) continue;
                    if (method.getReturnType() == Void.TYPE) continue;
                    method.setAccessible(true);
                    final String tag = className + "#" + name;
                    XpHooks.hookAfter(method, "lyrics:net:" + tag, param -> {
                        pairRequestWithBody(param.args, param.getResult(), source);
                    });
                    hooked++;
                }
            } catch (Throwable ignored) {
            }
        }
        XpLog.log(NativeSpicyLyricsHook.TAG + " native lyrics response pairing hooks=" + hooked);
    }

    private static volatile MethodCache cachedRequestUrl;
    private static volatile MethodCache cachedResponseBody;
    private static final ConcurrentHashMap<Class<?>, Method> REQUEST_URL_METHODS =
            new ConcurrentHashMap<>(4);
    private static final ConcurrentHashMap<Class<?>, Method> RESPONSE_BODY_METHODS =
            new ConcurrentHashMap<>(4);

    private static void putPending(Object body, String trackId) {
        synchronized (PENDING) {
            PENDING.put(body, trackId);
            pendingCount = PENDING.size();
        }
    }

    private static String removePending(Object body) {
        if (pendingCount == 0) return null;
        synchronized (PENDING) {
            String removed = PENDING.remove(body);
            pendingCount = PENDING.size();
            return removed;
        }
    }

    private static void pairRequestWithBody(Object[] args, Object response,
                                            NativeLyricsSource source) {
        try {
            if (response == null || args == null || args.length == 0) return;
            String url = readUrl(args[0]);
            if (url == null || !isLyricsUrl(url)) return;
            String trackId = trackIdFromLyricsUrl(url);
            if (trackId.isEmpty()) return;
            Object body = readResponseBody(response);
            if (body != null) putPending(body, trackId);
        } catch (Throwable ignored) {
        }
    }

    /** Reads the body Spotify is about to parse, then clears the pairing entry. */
    private static void hookResponseBody(ClassLoader classLoader, NativeLyricsSource source) {
        try {
            Class<?> body = XpReflect.findClassIfExists("okhttp3.ResponseBody", classLoader);
            if (body == null) {
                XpLog.log(NativeSpicyLyricsHook.TAG + " native lyrics response hook: no ResponseBody");
                return;
            }
            XpHooks.hookAllMethods(body, "string", "lyrics:net:ResponseBody#string",
                    (XpHooks.After) param -> capture(param.thisObject, param.getResult()));
            XpHooks.hookAllMethods(body, "bytes", "lyrics:net:ResponseBody#bytes",
                    (XpHooks.After) param -> captureBytes(param.thisObject, param.getResult()));
            XpHooks.hookAllMethods(body, "close", "lyrics:net:ResponseBody#close",
                    (XpHooks.After) param -> forgetPending(param.thisObject));
            XpLog.log(NativeSpicyLyricsHook.TAG + " native lyrics response body hooks installed");
        } catch (Throwable t) {
            XpLog.log(TAG + " response body hook failed: " + t);
        }
    }

    private static void captureBytes(Object body, Object result) {
        try {
            if (body == null || !(result instanceof byte[])) return;
            String paired = removePending(body);
            byte[] raw = (byte[]) result;
            int len = raw.length;
            if (len < 32) return;
            int start = firstNonWhitespaceIndex(raw);
            if (start < 0) return;
            byte first = raw[start];
            // NativeLyricsSource.captureColorLyricsResponse only parses JSON objects/arrays.
            // Reject binary payloads (artwork, protobuf, media) before UTF-8 decoding.
            if (first != '{' && first != '[') return;
            int end = len;
            while (end > start && (raw[end - 1] & 0xFF) <= ' ') end--;
            if (end - start < 32) return;
            boolean hasPaired = !LyricUtils.isBlank(paired);
            if (!hasPaired && !looksLikeLyricsJsonBytes(raw, start, end)) return;
            String text = new String(raw, start, end - start, StandardCharsets.UTF_8);
            if (text.length() < 32) return;
            dispatchCaptured(hasPaired ? paired : null, text);
        } catch (Throwable ignored) {
        }
    }

    private static void capture(Object body, Object payload) {
        try {
            if (body == null || !(payload instanceof String)) return;
            String paired = removePending(body);
            captureString(paired, (String) payload);
        } catch (Throwable ignored) {
        }
    }

    private static void captureString(String paired, String raw) {
        int len = raw.length();
        if (len < 32) return;
        int start = 0;
        while (start < len && raw.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && raw.charAt(end - 1) <= ' ') end--;
        if (end - start < 32) return;
        char first = raw.charAt(start);
        if (first != '{' && first != '[') return;
        boolean hasPaired = !LyricUtils.isBlank(paired);
        if (!hasPaired && !looksLikeLyricsJson(raw, start, end)) return;
        String text = (start == 0 && end == len) ? raw : raw.substring(start, end);
        dispatchCaptured(hasPaired ? paired : null, text);
    }

    private static void dispatchCaptured(String paired, String text) {
        String trackId = paired != null ? paired : embeddedTrackId(text);
        if (LyricUtils.isBlank(trackId)) trackId = currentTrackId();
        if (LyricUtils.isBlank(trackId)) return;
        NativeLyricsSource current = source();
        if (current != null) current.captureColorLyricsResponse(trackId, text);
    }

    private static int firstNonWhitespaceIndex(byte[] raw) {
        for (int i = 0, len = raw.length; i < len; i++) {
            if ((raw[i] & 0xFF) > ' ') return i;
        }
        return -1;
    }

    /**
     * 3-anchor SIMD {@link String#indexOf(String)} detector matching the exact 6 lyrics keys
     * ({@code "words"}, {@code "Words"}, {@code "text"}, {@code "Text"}, {@code "startTime},
     * {@code "StartTime}). Each scan hits HotSpot's AVX2 {@code StringLatin1.indexOf} intrinsic.
     */
    private static boolean looksLikeLyricsJson(String text, int start, int end) {
        int base = start + 2;
        if (base >= end) return false;
        int pos = base;
        int maxWords = end - 5;
        while (pos <= maxWords) {
            int idx = text.indexOf("ords\"", pos);
            if (idx < 0 || idx > maxWords) break;
            if (text.charAt(idx - 2) == '"') {
                char lead = text.charAt(idx - 1);
                if (lead == 'w' || lead == 'W') return true;
            }
            pos = idx + 1;
        }
        pos = base;
        int maxText = end - 4;
        while (pos <= maxText) {
            int idx = text.indexOf("ext\"", pos);
            if (idx < 0 || idx > maxText) break;
            if (text.charAt(idx - 2) == '"') {
                char lead = text.charAt(idx - 1);
                if (lead == 't' || lead == 'T') return true;
            }
            pos = idx + 1;
        }
        pos = base;
        int maxStart = end - 8;
        while (pos <= maxStart) {
            int idx = text.indexOf("tartTime", pos);
            if (idx < 0 || idx > maxStart) break;
            if (text.charAt(idx - 2) == '"') {
                char lead = text.charAt(idx - 1);
                if (lead == 's' || lead == 'S') return true;
            }
            pos = idx + 1;
        }
        return false;
    }

    private static boolean looksLikeLyricsJsonBytes(byte[] raw, int start, int end) {
        int limit = end - 6;
        for (int i = start; i <= limit; i++) {
            if (raw[i] != '"') continue;
            int c = raw[i + 1] & 0xFF;
            if (c == 'w' || c == 'W') {
                if (i + 7 <= end
                        && raw[i + 2] == 'o'
                        && raw[i + 3] == 'r'
                        && raw[i + 4] == 'd'
                        && raw[i + 5] == 's'
                        && raw[i + 6] == '"') {
                    return true;
                }
            } else if (c == 't' || c == 'T') {
                if (raw[i + 2] == 'e'
                        && raw[i + 3] == 'x'
                        && raw[i + 4] == 't'
                        && raw[i + 5] == '"') {
                    return true;
                }
            } else if (c == 's' || c == 'S') {
                if (i + 10 <= end
                        && raw[i + 2] == 't'
                        && raw[i + 3] == 'a'
                        && raw[i + 4] == 'r'
                        && raw[i + 5] == 't'
                        && raw[i + 6] == 'T'
                        && raw[i + 7] == 'i'
                        && raw[i + 8] == 'm'
                        && raw[i + 9] == 'e') {
                    return true;
                }
            }
        }
        return false;
    }

    /** Releases a paired body when the host closes it without reading the payload. */
    static void forgetPending(Object body) {
        if (body != null) removePending(body);
    }

    /** Track identity carried by the payload itself, when the response includes one. */
    private static String embeddedTrackId(String json) {
        try {
            int len = json.length();
            int from = 0;
            while (true) {
                int idx = json.indexOf("spotify:track:", from);
                if (idx < 0) return "";
                int idStart = idx + 14;
                if (idStart + 22 <= len && isTrackId22(json, idStart)) {
                    return json.substring(idStart, idStart + 22);
                }
                from = idStart;
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static volatile NativeLyricsSource source;
    private static volatile NativeLyricsCaptureHook.TrackProvider hint;

    static void bind(NativeLyricsSource value) {
        source = value;
    }

    private static NativeLyricsSource source() {
        return source;
    }

    /** Current-track fallback for responses that carry no track identity of their own. */
    private static String currentTrackId() {
        try {
            NativeLyricsCaptureHook.TrackProvider provider = hint;
            if (provider == null) return "";
            com.eza.spicyex.SpotifyTrack track = provider.getCurrentTrack();
            return track == null ? "" : com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri(track.uri);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isLyricsUrl(String url) {
        int len = url.length();
        if (len < 9) return false;
        return hasLyricsMarker(url, len, 'y') || hasLyricsMarker(url, len, 'Y');
    }

    private static boolean hasLyricsMarker(String url, int len, char yChar) {
        int limit = len - 5;
        int pos = 1;
        while (pos <= limit) {
            int y = url.indexOf(yChar, pos);
            if (y < 0 || y > limit) return false;
            if ((url.charAt(y - 1) | 0x20) == 'l'
                    && (url.charAt(y + 1) | 0x20) == 'r'
                    && (url.charAt(y + 2) | 0x20) == 'i'
                    && (url.charAt(y + 3) | 0x20) == 'c'
                    && (url.charAt(y + 4) | 0x20) == 's') {
                if (y >= 7
                        && url.charAt(y - 2) == '-'
                        && (url.charAt(y - 3) | 0x20) == 'r'
                        && (url.charAt(y - 4) | 0x20) == 'o'
                        && (url.charAt(y - 5) | 0x20) == 'l'
                        && (url.charAt(y - 6) | 0x20) == 'o'
                        && (url.charAt(y - 7) | 0x20) == 'c') {
                    return true;
                }
                if (y + 8 <= len
                        && url.charAt(y + 5) == '/'
                        && (url.charAt(y + 6) | 0x20) == 'v') {
                    char ver = url.charAt(y + 7);
                    if (ver == '2' || ver == '3') return true;
                }
            }
            pos = y + 1;
        }
        return false;
    }

    /** The track id is the last path segment of the color-lyrics URL. */
    private static String trackIdFromLyricsUrl(String url) {
        try {
            int query = url.indexOf('?');
            int pathEnd = query > 0 ? query : url.length();
            int slash = url.lastIndexOf('/', pathEnd - 1);
            int segStart = slash + 1;
            if (pathEnd - segStart == 22 && isTrackId22(url, segStart)) {
                return url.substring(segStart, pathEnd);
            }
            // Zero-regex fallback matching Pattern.compile("([A-Za-z0-9]{22})") on path.
            int run = 0;
            for (int i = 0; i < pathEnd; i++) {
                if (isAsciiAlphaNum(url.charAt(i))) {
                    if (++run == 22) return url.substring(i - 21, i + 1);
                } else {
                    run = 0;
                }
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isAsciiAlphaNum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static boolean isTrackId22(String s, int offset) {
        for (int i = 0; i < 22; i++) {
            if (!isAsciiAlphaNum(s.charAt(offset + i))) return false;
        }
        return true;
    }

    private static String readUrl(Object request) {
        try {
            if (request == null) return null;
            if (request instanceof String) return (String) request;
            try {
                if (request instanceof Request) {
                    HttpUrl url = ((Request) request).url();
                    return url == null ? null : url.toString();
                }
            } catch (LinkageError ignored) {
            }
            Object url = invokeRequestUrl(request);
            return url == null ? null : url.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object readResponseBody(Object response) {
        try {
            try {
                if (response instanceof Response) {
                    return ((Response) response).body();
                }
            } catch (LinkageError ignored) {
            }
            return invokeResponseBody(response);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method resolveZeroArgMethod(Class<?> cls, String name,
                                               ConcurrentHashMap<Class<?>, Method> table) {
        Method method = table.get(cls);
        if (method != null) return method;
        try {
            method = cls.getMethod(name);
            method.setAccessible(true);
            if (table.size() < 32) table.putIfAbsent(cls, method);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeRequestUrl(Object request) {
        try {
            Class<?> cls = request.getClass();
            MethodCache cache = cachedRequestUrl;
            Method method;
            if (cache != null && cache.owner == cls) {
                method = cache.method;
            } else {
                method = resolveZeroArgMethod(cls, "url", REQUEST_URL_METHODS);
                if (method != null) cachedRequestUrl = new MethodCache(cls, method);
            }
            return method == null ? null : method.invoke(request, NO_ARGS);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeResponseBody(Object response) {
        try {
            Class<?> cls = response.getClass();
            MethodCache cache = cachedResponseBody;
            Method method;
            if (cache != null && cache.owner == cls) {
                method = cache.method;
            } else {
                method = resolveZeroArgMethod(cls, "body", RESPONSE_BODY_METHODS);
                if (method != null) cachedResponseBody = new MethodCache(cls, method);
            }
            return method == null ? null : method.invoke(response, NO_ARGS);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
