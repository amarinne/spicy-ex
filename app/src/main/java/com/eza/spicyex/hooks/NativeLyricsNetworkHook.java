package com.eza.spicyex.hooks;

import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.xposed.platform.XpHooks;
import com.eza.spicyex.xposed.platform.XpLog;
import com.eza.spicyex.xposed.platform.XpReflect;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** Response body instance to the track whose color-lyrics request produced it. */
    private static final Map<Object, String> PENDING =
            Collections.synchronizedMap(new IdentityHashMap<>());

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

    private static final Pattern EMBEDDED_TRACK_PATTERN =
            Pattern.compile("spotify:track:([A-Za-z0-9]{22})");
    private static final Pattern TRACK_ID_PATTERN =
            Pattern.compile("([A-Za-z0-9]{22})");

    private static volatile Class<?> cachedRequestClass;
    private static volatile Method cachedRequestUrlMethod;
    private static volatile Class<?> cachedResponseClass;
    private static volatile Method cachedResponseBodyMethod;

    private static void pairRequestWithBody(Object[] args, Object response,
                                            NativeLyricsSource source) {
        try {
            if (response == null || args == null || args.length == 0) return;
            String url = readUrl(args[0]);
            if (url == null || !isLyricsUrl(url)) return;
            String trackId = trackIdFromLyricsUrl(url);
            if (trackId.isEmpty()) return;
            Object body = invokeResponseBody(response);
            if (body != null) PENDING.put(body, trackId);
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
            String paired = PENDING.remove(body);
            byte[] raw = (byte[]) result;
            if (raw.length < 32) return;
            byte first = firstNonWhitespaceByte(raw);
            // NativeLyricsSource.captureColorLyricsResponse only parses JSON objects/arrays.
            // Reject binary payloads (artwork, protobuf, media) before UTF-8 decoding.
            if (first != '{' && first != '[') return;
            captureString(paired, new String(raw, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static void capture(Object body, Object payload) {
        try {
            if (body == null || !(payload instanceof String)) return;
            String paired = PENDING.remove(body);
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
        if (LyricUtils.isBlank(paired) && !looksLikeLyricsJson(raw)) return;
        String text = (start == 0 && end == len) ? raw : raw.substring(start, end);
        String trackId = !LyricUtils.isBlank(paired) ? paired : embeddedTrackId(text);
        if (LyricUtils.isBlank(trackId)) trackId = currentTrackId();
        if (LyricUtils.isBlank(trackId)) return;
        NativeLyricsSource current = source();
        if (current != null) current.captureColorLyricsResponse(trackId, text);
    }

    private static byte firstNonWhitespaceByte(byte[] raw) {
        for (int i = 0; i < raw.length; i++) {
            int b = raw[i] & 0xFF;
            if (b > ' ') return (byte) b;
        }
        return 0;
    }

    private static boolean looksLikeLyricsJson(String text) {
        return text.indexOf("\"words\"") >= 0
                || text.indexOf("\"Words\"") >= 0
                || text.indexOf("\"text\"") >= 0
                || text.indexOf("\"Text\"") >= 0
                || text.indexOf("\"startTime") >= 0
                || text.indexOf("\"StartTime") >= 0;
    }

    /** Releases a paired body when the host closes it without reading the payload. */
    static void forgetPending(Object body) {
        if (body != null) PENDING.remove(body);
    }

    /** Track identity carried by the payload itself, when the response includes one. */
    private static String embeddedTrackId(String json) {
        try {
            if (json.indexOf("spotify:track:") < 0) return "";
            Matcher matcher = EMBEDDED_TRACK_PATTERN.matcher(json);
            if (matcher.find()) return matcher.group(1);
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static NativeLyricsSource source;
    private static NativeLyricsCaptureHook.TrackProvider hint;

    static void bind(NativeLyricsSource value) {
        source = value;
    }

    private static NativeLyricsSource source() {
        return source;
    }

    /** Current-track fallback for responses that carry no track identity of their own. */
    private static String currentTrackId() {
        try {
            if (hint == null) return "";
            com.eza.spicyex.SpotifyTrack track = hint.getCurrentTrack();
            return track == null ? "" : com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri(track.uri);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isLyricsUrl(String url) {
        return containsAsciiIgnoreCase(url, "color-lyrics")
                || containsAsciiIgnoreCase(url, "lyrics/v3")
                || containsAsciiIgnoreCase(url, "lyrics/v2");
    }

    private static boolean containsAsciiIgnoreCase(String haystack, String lowerNeedle) {
        int nLen = lowerNeedle.length();
        int max = haystack.length() - nLen;
        if (max < 0) return false;
        char firstLower = lowerNeedle.charAt(0);
        char firstUpper = (firstLower >= 'a' && firstLower <= 'z') ? (char) (firstLower - 32) : firstLower;
        for (int i = 0; i <= max; i++) {
            char c = haystack.charAt(i);
            if (c != firstLower && c != firstUpper) continue;
            if (haystack.regionMatches(true, i, lowerNeedle, 0, nLen)) return true;
        }
        return false;
    }

    /** The track id is the last path segment of the color-lyrics URL. */
    private static String trackIdFromLyricsUrl(String url) {
        try {
            String path = url;
            int query = path.indexOf('?');
            if (query > 0) path = path.substring(0, query);
            int slash = path.lastIndexOf('/');
            String last = slash >= 0 ? path.substring(slash + 1) : path;
            if (isTrackId22(last)) return last;
            Matcher matcher = TRACK_ID_PATTERN.matcher(path);
            return matcher.find() ? matcher.group(1) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isTrackId22(String s) {
        if (s.length() != 22) return false;
        for (int i = 0; i < 22; i++) {
            char c = s.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return true;
    }

    private static String readUrl(Object request) {
        try {
            if (request == null) return null;
            if (request instanceof String) return (String) request;
            Object url = invokeRequestUrl(request);
            return url == null ? null : url.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeRequestUrl(Object request) {
        try {
            Class<?> cls = request.getClass();
            Method method = cachedRequestClass == cls ? cachedRequestUrlMethod : null;
            if (method == null) {
                method = cls.getMethod("url");
                method.setAccessible(true);
                cachedRequestUrlMethod = method;
                cachedRequestClass = cls;
            }
            return method.invoke(request);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeResponseBody(Object response) {
        try {
            Class<?> cls = response.getClass();
            Method method = cachedResponseClass == cls ? cachedResponseBodyMethod : null;
            if (method == null) {
                method = cls.getMethod("body");
                method.setAccessible(true);
                cachedResponseBodyMethod = method;
                cachedResponseClass = cls;
            }
            return method.invoke(response);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
