package com.eza.spicyex.perf;

import android.os.Handler;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.DetectionResult;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ScriptClassifier;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.language.ChineseOutputStyle;
import com.eza.spicyex.lyrics.language.ChineseSongGuess;
import com.eza.spicyex.lyrics.language.JapaneseReadingEngine;
import com.eza.spicyex.lyrics.language.MandarinReadings;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.lyrics.language.SpicyRomanizer;
import com.eza.spicyex.lyrics.language.mandarin.MandarinEza;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReader;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReadingLine;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.processing.LyricsSecondaryProcessor;
import com.eza.spicyex.lyrics.processing.LyricsSoundLane;
import com.eza.spicyex.lyrics.providers.LyricsParser;
import com.eza.spicyex.lyrics.providers.NativeLyricsSource;
import com.eza.spicyex.lyrics.reading.JapaneseReading;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.render.LyricsAnimationApplier;
import com.eza.spicyex.lyrics.render.LyricsLineAnimationState;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.DerivedLayerArtifact;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.testsupport.FakeAndroidContext;
import com.eza.spicyex.xposed.platform.XpHooks;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.github.libxposed.api.XposedInterface;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Repeatable JVM performance benchmark suite covering Spicy EX hot paths:
 * model pack load, song reading pipelines, Chinese Auto Mode, Spotify-wide OkHttp hook overhead,
 * per-frame animation math, and lyrics document open/parse/fingerprint.
 *
 * <p>Excluded from normal test runs via {@code optInTestTools['perf-bench']}.
 */
public final class PerformanceBenchmarkTest {
    private static final Object THREAD_MX = threadMxBean();
    private static final Method GET_ALLOC_BYTES = threadAllocMethod();
    private static volatile long blackhole;

    private static Object threadMxBean() {
        try {
            Class<?> mf = Class.forName("java.lang.management.ManagementFactory");
            Object bean = mf.getMethod("getThreadMXBean").invoke(null);
            Class<?> sun = Class.forName("com.sun.management.ThreadMXBean");
            if (sun.isInstance(bean) && (Boolean) sun.getMethod("isThreadAllocatedMemorySupported").invoke(bean)) {
                sun.getMethod("setThreadAllocatedMemoryEnabled", boolean.class).invoke(bean, true);
                return bean;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Method threadAllocMethod() {
        if (THREAD_MX == null) return null;
        try {
            return Class.forName("com.sun.management.ThreadMXBean")
                    .getMethod("getThreadAllocatedBytes", long.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long allocatedBytes() {
        if (THREAD_MX == null || GET_ALLOC_BYTES == null) return -1L;
        try {
            return (Long) GET_ALLOC_BYTES.invoke(THREAD_MX, Thread.currentThread().getId());
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    @FunctionalInterface
    private interface BenchBody {
        long run() throws Exception;
    }

    private static final class BenchResult {
        final String name;
        final int runs;
        final double medianMs;
        final double meanMs;
        final double minMs;
        final double maxMs;
        final double cvPct;
        final double medianAllocMb;

        BenchResult(String name, int runs, double medianMs, double meanMs, double minMs,
                    double maxMs, double cvPct, double medianAllocMb) {
            this.name = name;
            this.runs = runs;
            this.medianMs = medianMs;
            this.meanMs = meanMs;
            this.minMs = minMs;
            this.maxMs = maxMs;
            this.cvPct = cvPct;
            this.medianAllocMb = medianAllocMb;
        }
    }

    private static BenchResult measure(String name, int warmup, int runs, BenchBody body) throws Exception {
        for (int i = 0; i < warmup; i++) {
            blackhole ^= body.run();
        }
        double[] timesMs = new double[runs];
        double[] allocsMb = new double[runs];
        for (int i = 0; i < runs; i++) {
            long allocBefore = allocatedBytes();
            long startNs = System.nanoTime();
            long checksum = body.run();
            long elapsedNs = System.nanoTime() - startNs;
            long allocAfter = allocatedBytes();
            blackhole ^= checksum;
            timesMs[i] = elapsedNs / 1_000_000.0;
            allocsMb[i] = (allocBefore >= 0 && allocAfter >= allocBefore)
                    ? (allocAfter - allocBefore) / (1024.0 * 1024.0) : -1.0;
        }
        double[] sortedTimes = timesMs.clone();
        Arrays.sort(sortedTimes);
        double medianMs = sortedTimes[runs / 2];
        double sum = 0.0;
        for (double v : timesMs) sum += v;
        double meanMs = sum / runs;
        double variance = 0.0;
        for (double v : timesMs) {
            double d = v - meanMs;
            variance += d * d;
        }
        double stddev = Math.sqrt(variance / runs);
        double cvPct = meanMs > 0.0 ? (stddev / meanMs) * 100.0 : 0.0;
        double[] sortedAllocs = allocsMb.clone();
        Arrays.sort(sortedAllocs);
        double medianAllocMb = sortedAllocs[runs / 2];
        return new BenchResult(name, runs, medianMs, meanMs, sortedTimes[0], sortedTimes[runs - 1],
                cvPct, medianAllocMb);
    }

    @Test
    public void runScoreboard() throws Exception {
        String filter = System.getProperty("spicy.perfFilter", "").trim();
        List<BenchResult> results = new ArrayList<>();

        if (matches(filter, "mandarin_pack_load")) {
            results.add(benchMandarinPackLoad());
        }
        if (matches(filter, "jmdict_pack_load")) {
            results.add(benchJmdictPackLoad());
        }
        if (matches(filter, "mandarin_eza_synced_song")) {
            results.add(benchMandarinEzaSyncedSong());
        }
        if (matches(filter, "mandarin_reader_raw_48")) {
            results.add(benchMandarinReaderRaw48());
        }
        if (matches(filter, "japanese_synced_song")) {
            results.add(benchJapaneseSyncedSong());
        }
        if (matches(filter, "chinese_song_guess_20")) {
            results.add(benchChineseSongGuess20());
        }
        if (matches(filter, "cantonese_eza_synced_song")) {
            results.add(benchCantoneseEzaSyncedSong());
        }
        if (matches(filter, "korean_synced_song")) {
            results.add(benchKoreanSyncedSong());
        }
        if (matches(filter, "network_hook_spotify_traffic")) {
            results.add(benchNetworkHookSpotifyTraffic());
        }
        if (matches(filter, "frame_loop_600f_apple")) {
            results.add(benchFrameLoop600fApple());
        }
        if (matches(filter, "document_open_pipeline")) {
            results.add(benchDocumentOpenPipeline());
        }

        StringBuilder sb = new StringBuilder();
        sb.append("\n=== SPICY EX JVM PERFORMANCE SCOREBOARD ===\n");
        sb.append(String.format(Locale.ROOT,
                "%-30s | %9s | %9s | %9s | %9s | %6s | %4s | %9s%n",
                "benchmark", "median_ms", "mean_ms", "min_ms", "max_ms", "cv_%", "runs", "alloc_MB"));
        sb.append("-------------------------------+-----------+-----------+-----------+-----------+--------+------+----------\n");
        for (BenchResult r : results) {
            sb.append(String.format(Locale.ROOT,
                    "%-30s | %9.2f | %9.2f | %9.2f | %9.2f | %5.1f%% | %4d | %9.2f%n",
                    r.name, r.medianMs, r.meanMs, r.minMs, r.maxMs, r.cvPct, r.runs, r.medianAllocMb));
        }
        sb.append("blackhole=").append(blackhole).append('\n');
        System.out.println(sb.toString());
        assertFalse("at least one benchmark ran", results.isEmpty());
    }

    private static boolean matches(String filter, String name) {
        if (filter.isEmpty()) return true;
        for (String part : filter.split(",")) {
            if (name.contains(part.trim())) return true;
        }
        return false;
    }

    // ---- 1. Mandarin g2pM + Jieba pack cold load ------------------------------------------

    private BenchResult benchMandarinPackLoad() throws Exception {
        // Pre-read raw pack bytes into memory once so I/O cache noise does not skew parse/verify timing.
        Map<String, byte[]> files = new HashMap<>();
        byte[] manifest = readResourceBytes("/" + MandarinReader.PACK_DIRECTORY + "manifest.json");
        for (String path : MandarinReader.packPaths()) {
            String name = path.substring(MandarinReader.PACK_DIRECTORY.length());
            if (!"manifest.json".equals(name)) {
                files.put(name, readResourceBytes("/" + path));
            }
        }
        MandarinReader.PackSource inMemoryPack = new MandarinReader.PackSource() {
            @Override public byte[] manifest() { return manifest; }
            @Override public byte[] file(String fileName) throws IOException {
                byte[] b = files.get(fileName);
                if (b == null) throw new IOException("missing " + fileName);
                return b;
            }
        };
        return measure("mandarin_pack_load", 1, 5, () -> {
            MandarinReader reader = MandarinReader.load(inMemoryPack);
            return reader.assetVersion().length();
        });
    }

    // ---- 2. Japanese JMdict cold load -----------------------------------------------------

    private BenchResult benchJmdictPackLoad() throws Exception {
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        return measure("jmdict_pack_load", 1, 5, () -> {
            engine.trimMemory();
            Object furigana = engine.jmdictFurigana();
            Map<String, String> preferred = engine.jmdictPreferredReadings();
            assertNotNull(furigana);
            assertNotNull(preferred);
            return preferred.size() + furigana.hashCode();
        });
    }

    // ---- 3. Mandarin eza式 word-synced 48-line song through Sound lane --------------------

    private BenchResult benchMandarinEzaSyncedSong() throws Exception {
        assertNotNull(MandarinReadings.reader());
        List<String> lines = loadMandarinSongLines48();
        RomanizationOptions opts = new RomanizationOptions(
                SpotifyPlusConfig.CHINESE_MODE_PINYIN, KoreanDisplayMode.RR_STANDARD.value,
                true, SpicyRomanizer.CYRILLIC_RUSSIAN, false, ChineseOutputStyle.EZA);
        return measure("mandarin_eza_synced_song", 1, 7, () -> {
            LyricsDocument doc = buildSyncedDoc("zh", lines, true, false);
            return runSoundLaneSync(doc, opts);
        });
    }

    // ---- 4. Mandarin raw engine 48 distinct lines -----------------------------------------

    private BenchResult benchMandarinReaderRaw48() throws Exception {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);
        List<String> lines = loadDistinctMandarinLines(48);
        return measure("mandarin_reader_raw_48", 2, 9, () -> {
            long acc = 0;
            for (String line : lines) {
                MandarinReadingLine read = reader.read(line);
                String rendered = MandarinEza.render(read, true);
                acc += rendered.length();
            }
            return acc;
        });
    }

    // ---- 5. Japanese word-synced 48-line song through Sound lane --------------------------

    private BenchResult benchJapaneseSyncedSong() throws Exception {
        // Warm Japanese engine resources first so this isolates song-processing cost.
        JapaneseReadingEngine.shared().tokenizer();
        JapaneseReadingEngine.shared().jmdictFurigana();
        JapaneseReadingEngine.shared().jmdictPreferredReadings();
        List<String> lines = loadJapaneseSongLines48();
        RomanizationOptions opts = RomanizationOptions.DEFAULTS;
        return measure("japanese_synced_song", 5, 11, () -> {
            LyricsDocument doc = buildSyncedDoc("ja", lines, true, true);
            return runSoundLaneSync(doc, opts);
        });
    }

    // ---- 6. Chinese Auto Mode song guess (20 songs: 10 Mandarin + 10 Cantonese) -----------

    private BenchResult benchChineseSongGuess20() throws Exception {
        List<List<String>> songs = buildChineseGuessCorpus20();
        return measure("chinese_song_guess_20", 5, 11, () -> {
            long acc = 0;
            for (List<String> song : songs) {
                ChineseSongGuess.Result r = ChineseSongGuess.guess(song);
                acc += r.lineCount + (r.language == null ? 0 : r.language.length());
            }
            return acc;
        });
    }

    // ---- 7. Cantonese eza式 word-synced 48-line song through Sound lane -------------------

    private BenchResult benchCantoneseEzaSyncedSong() throws Exception {
        List<String> lines = loadCantoneseSongLines48();
        RomanizationOptions opts = new RomanizationOptions(
                SpotifyPlusConfig.CHINESE_MODE_JYUTPING, KoreanDisplayMode.RR_STANDARD.value,
                true, SpicyRomanizer.CYRILLIC_RUSSIAN, false, ChineseOutputStyle.EZA);
        return measure("cantonese_eza_synced_song", 5, 11, () -> {
            LyricsDocument doc = buildSyncedDoc("zh", lines, true, false);
            return runSoundLaneSync(doc, opts);
        });
    }

    // ---- 8. Korean word-synced 48-line song through Sound lane ----------------------------

    private BenchResult benchKoreanSyncedSong() throws Exception {
        List<String> lines = loadKoreanSongLines48();
        RomanizationOptions opts = RomanizationOptions.DEFAULTS;
        return measure("korean_synced_song", 5, 11, () -> {
            LyricsDocument doc = buildSyncedDoc("ko", lines, true, false);
            return runSoundLaneSync(doc, opts);
        });
    }

    // ---- 9. Spotify-wide OkHttp network hook overhead -------------------------------------

    private BenchResult benchNetworkHookSpotifyTraffic() throws Exception {
        Map<String, XposedInterface.Hooker> hooks = new HashMap<>();
        Map<String, Method> methods = new HashMap<>();
        XpHooks.unhookAll();
        XpHooks.attach((XposedInterface) proxy(XposedInterface.class, (p, m, args) -> {
            Method executable = (Method) args[0];
            return proxy(XposedInterface.HookBuilder.class, (builder, op, values) -> {
                if ("intercept".equals(op.getName())) {
                    if (executable.getDeclaringClass() == ResponseBody.class) {
                        hooks.put(executable.getName(), (XposedInterface.Hooker) values[0]);
                        methods.put(executable.getName(), executable);
                    }
                    return proxy(XposedInterface.HookHandle.class, (h, a, ignored) -> null);
                }
                return builder;
            });
        }));
        NativeLyricsSource source = new NativeLyricsSource(null, null);
        AtomicInteger captured = new AtomicInteger();
        source.addNativeListener((id, doc) -> captured.incrementAndGet());
        Class<?> hookClass = Class.forName("com.eza.spicyex.hooks.NativeLyricsNetworkHook");
        Method installMethod = hookClass.getDeclaredMethod(
                "install", ClassLoader.class, NativeLyricsSource.class,
                Class.forName("com.eza.spicyex.hooks.NativeLyricsCaptureHook$TrackProvider"));
        installMethod.setAccessible(true);
        installMethod.invoke(null, getClass().getClassLoader(), source, null);

        Method bindMethod = hookClass.getDeclaredMethod("bind", NativeLyricsSource.class);
        bindMethod.setAccessible(true);

        Method pairMethod = hookClass.getDeclaredMethod(
                "pairRequestWithBody", Object[].class, Object.class, NativeLyricsSource.class);
        pairMethod.setAccessible(true);

        byte[] binaryPayload = new byte[64 * 1024];
        for (int i = 0; i < binaryPayload.length; i++) binaryPayload[i] = (byte) (0x89 + (i * 31));
        StringBuilder apiJson = new StringBuilder(8192);
        apiJson.append("{\"items\":[");
        for (int i = 0; i < 40; i++) {
            if (i > 0) apiJson.append(',');
            apiJson.append("{\"id\":\"item").append(i)
                    .append("\",\"uri\":\"spotify:album:4aawyAB9vmqN3uQ7FjRGTy\",\"name\":\"Track ")
                    .append(i).append("\",\"popularity\":72,\"duration_ms\":215000}");
        }
        apiJson.append("]}");
        String apiJsonStr = apiJson.toString();
        String lyricsJson = "{\"lines\":[{\"words\":\"Hello world\",\"startTimeInMs\":1000}]}";

        MediaType binType = MediaType.get("application/octet-stream");
        MediaType jsonType = MediaType.get("application/json");
        Request artReq = new Request.Builder().url("https://i.scdn.co/image/ab67616d0000b273abcdef0123456789").build();
        Request apiReq = new Request.Builder().url("https://api-partner.spotify.com/pathfinder/v1/query?op=getTrack").build();
        Request lyricsReq = new Request.Builder().url("https://spclient.wg.spotify.com/color-lyrics/v2/track/aaaaaaaaaaaaaaaaaaaaaa").build();

        XposedInterface.Hooker bytesHook = hooks.get("bytes");
        XposedInterface.Hooker stringHook = hooks.get("string");
        XposedInterface.Hooker closeHook = hooks.get("close");
        Method bytesMethod = methods.get("bytes");
        Method stringMethod = methods.get("string");
        Method closeMethod = methods.get("close");
        assertNotNull(bytesHook);
        assertNotNull(stringHook);
        assertNotNull(closeHook);

        try {
            return measure("network_hook_spotify_traffic", 2, 9, () -> {
                long acc = 0;
                for (int i = 0; i < 1000; i++) {
                    ResponseBody binBody = ResponseBody.create(binType, binaryPayload);
                    Response binResp = new Response.Builder().request(artReq).protocol(Protocol.HTTP_2)
                            .code(200).message("OK").body(binBody).build();
                    pairMethod.invoke(null, new Object[]{artReq}, binResp, source);
                    byte[] got = (byte[]) invokeHook(bytesHook, bytesMethod, binBody);
                    invokeHook(closeHook, closeMethod, binBody);
                    acc += got.length;

                    ResponseBody jsonBody = ResponseBody.create(jsonType, apiJsonStr);
                    Response jsonResp = new Response.Builder().request(apiReq).protocol(Protocol.HTTP_2)
                            .code(200).message("OK").body(jsonBody).build();
                    pairMethod.invoke(null, new Object[]{apiReq}, jsonResp, source);
                    String str = (String) invokeHook(stringHook, stringMethod, jsonBody);
                    invokeHook(closeHook, closeMethod, jsonBody);
                    acc += str.length();
                }
                for (int i = 0; i < 10; i++) {
                    ResponseBody lBody = ResponseBody.create(jsonType, lyricsJson);
                    Response lResp = new Response.Builder().request(lyricsReq).protocol(Protocol.HTTP_2)
                            .code(200).message("OK").body(lBody).build();
                    pairMethod.invoke(null, new Object[]{lyricsReq}, lResp, source);
                    String str = (String) invokeHook(stringHook, stringMethod, lBody);
                    invokeHook(closeHook, closeMethod, lBody);
                    acc += str.length();
                }
                assertTrue(captured.get() >= 10);
                return acc;
            });
        } finally {
            XpHooks.unhookAll();
            XpHooks.attach(null);
            bindMethod.invoke(null, (Object) null);
        }
    }

    // ---- 10. Per-frame lyric animation & timeline math (600 frames = 5s @ 120Hz) ----------

    private BenchResult benchFrameLoop600fApple() throws Exception {
        LyricsDocument doc = buildSyncedDoc("en", buildEnglishLines60(), true, false);
        LyricTimeline.applySyncedRows(doc);
        List<AppliedLine> rows = doc.appliedLines;
        assertTrue(rows.size() >= 60);

        final float[] sinkAcc = new float[1];
        LyricsAnimationApplier.StyleSink sink = new LyricsAnimationApplier.StyleSink() {
            @Override public void applyAlpha(android.view.View v, float a) { sinkAcc[0] += a; }
            @Override public void applyScale(android.view.View v, float sx, float sy) { sinkAcc[0] += sx + sy; }
            @Override public void applyTranslationY(android.view.View v, float ty) { sinkAcc[0] += ty; }
        };

        Method degenerateMethod = Class.forName("com.eza.spicyex.lyrics.render.LyricsFrameRenderer")
                .getDeclaredMethod("hasDegenerateWordTiming", AppliedLine.class);
        degenerateMethod.setAccessible(true);
        Method syncMotionMethod = Class.forName("com.eza.spicyex.lyrics.render.LyricsSyllableViewState")
                .getDeclaredMethod("syncSegmentMotion", SyllableSegment.class, boolean.class);
        syncMotionMethod.setAccessible(true);
        Method stepWordScaleMethod = Class.forName("com.eza.spicyex.lyrics.render.LyricsSyllableViewState")
                .getDeclaredMethod("stepWordScale", SyllableSegment.class, float.class, float.class, boolean.class);
        stepWordScaleMethod.setAccessible(true);
        Method stepWordYMethod = Class.forName("com.eza.spicyex.lyrics.render.LyricsSyllableViewState")
                .getDeclaredMethod("stepWordY", SyllableSegment.class, float.class, float.class, boolean.class);
        stepWordYMethod.setAccessible(true);

        return measure("frame_loop_600f_apple", 8, 15, () -> {
            long acc = 0;
            float dt = 1f / 120f;
            for (int frame = 0; frame < 600; frame++) {
                long posMs = 10_000L + frame * 8L;
                int primary = LyricTimeline.findPrimaryActiveRow(rows, posMs);
                int windowStart = Math.max(0, primary - 5);
                int windowEnd = Math.min(rows.size(), primary + 7);
                for (int r = windowStart; r < windowEnd; r++) {
                    AppliedLine line = rows.get(r);
                    for (int w = 0; w < line.words.size(); w++) {
                        syncMotionMethod.invoke(null, line.words.get(w), Boolean.TRUE);
                    }
                    LyricsLineAnimationState st = LyricsLineAnimationState.forLine(line, posMs, false, true);
                    float op = LyricsAnimationApplier.stepLineOpacity(line, st.active, st.sung, dt, true);
                    float sc = LyricsAnimationApplier.stepLineScale(line, st.scaleTarget, dt, true);
                    float gl = LyricsAnimationApplier.stepLineGlow(line, st.glowTarget, dt);
                    boolean deg = (Boolean) degenerateMethod.invoke(null, line);
                    if (st.active || st.sung) {
                        LyricsAnimationApplier.animateSyllables(
                                line, posMs, dt, 64f, sink,
                                true, false, true, true, false, false, false, true, true);
                        for (int w = 0; w < line.words.size(); w++) {
                            SyllableSegment seg = line.words.get(w);
                            float ws = (Float) stepWordScaleMethod.invoke(null, seg, 1.04f, dt, Boolean.FALSE);
                            float wy = (Float) stepWordYMethod.invoke(null, seg, -2f, dt, Boolean.FALSE);
                            acc += Float.floatToRawIntBits(ws + wy);
                        }
                    }
                    acc += Float.floatToRawIntBits(op + sc + gl) + (deg ? 1 : 0);
                }
            }
            return acc ^ Float.floatToRawIntBits(sinkAcc[0]);
        });
    }

    // ---- 11. Lyrics open: parse JSON + timeline + canonical base + fingerprint ------------

    private BenchResult benchDocumentOpenPipeline() throws Exception {
        String payload = buildSpicySyllablePayloadJson(60, 10);
        FakeAndroidContext ctx = new FakeAndroidContext();
        SpotifyTrack track = new SpotifyTrack("Bench Track", "Bench Artist", "Bench Album",
                "spotify:track:aaaaaaaaaaaaaaaaaaaaaa", 0L, "#000000", 0L, null, 210_000L, true);
        LyricsParser parser = new LyricsParser((c, doc) -> LyricsDocumentProcessor.finalizeParsedDocument(c, doc, 1));
        return measure("document_open_pipeline", 8, 15, () -> {
            LyricsDocument doc = parser.parseSpicyLyrics(ctx, track, payload, false);
            LyricTimeline.applySyncedRows(doc);
            CanonicalBase base = LyricsDocumentProcessor.canonicalBaseOf(doc);
            String fp = LyricsDocumentProcessor.publicationFingerprint(doc);
            List<SpicyTextDetection.Script> scripts = SpicyTextDetection.detectPresentScripts(
                    LyricsDocumentProcessor.collectText(doc), doc.language, "");
            return doc.appliedLines.size() + base.rows.size() + fp.length() + scripts.size();
        });
    }

    // ---- Helpers --------------------------------------------------------------------------

    private static long runSoundLaneSync(LyricsDocument doc, RomanizationOptions opts) {
        FakeAndroidContext ctx = new FakeAndroidContext();
        ExecutorService direct = new DirectExecutorService();
        LyricsSoundLane lane = new LyricsSoundLane(ctx, null, direct, direct, direct, new Handler(), 1);
        AtomicInteger entries = new AtomicInteger();
        doc.romanizationPending = true;
        lane.start(doc.trackId, 1, doc, true, opts, null, doc.language, false,
                (id, generation, snapshot) -> true,
                new LyricsSecondaryProcessor.Callback() {
                    @Override public void progress(String message) { }
                    @Override public void rerender(LayerKind kind, DerivedLayerArtifact artifact, String reason) {
                        if (artifact != null) entries.addAndGet(artifact.size());
                    }
                    @Override public void complete(LayerKind kind, DerivedLayerArtifact artifact,
                                                   LayerFailure failure, String detail, int elapsedMs) {
                        if (artifact != null) entries.addAndGet(artifact.size());
                    }
                });
        assertTrue("sound lane should produce entries", entries.get() > 0);
        return entries.get();
    }

    private static LyricsDocument buildSyncedDoc(String language, List<String> lines,
                                                 boolean withSyllables, boolean withSomeProviderFurigana) {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = "bench-track-" + language;
        doc.type = withSyllables ? "Syllable" : "Line";
        doc.language = language;
        doc.durationMs = lines.size() * 3500L + 5000L;
        doc.romanizationPending = true;
        long cursor = 1000L;
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i);
            LyricsLine line = new LyricsLine();
            line.text = text;
            line.startMs = cursor;
            line.endMs = cursor + 3200L;
            ScriptClassifier.ScriptClass sc = ScriptClassifier.classify(text);
            line.detection = DetectionResult.detected("r-" + i, text, sc, language, 0.99);
            if (withSyllables) {
                buildSyllables(line, language);
            }
            if (withSomeProviderFurigana && i % 5 == 0 && text.contains("明日")) {
                int idx = text.indexOf("明日");
                line.japaneseReading = new JapaneseReading(text, "", Collections.singletonList(
                        new JapaneseReading.FuriganaSegment(idx, idx + 2, "あした")));
            }
            doc.lines.add(line);
            cursor += 3500L;
        }
        return doc;
    }

    private static void buildSyllables(LyricsLine line, String language) {
        if ("en".equals(language) || "ko".equals(language)) {
            String[] words = line.text.split(" ");
            long step = Math.max(120L, (line.endMs - line.startMs) / Math.max(1, words.length));
            int cpCursor = 0;
            for (int w = 0; w < words.length; w++) {
                SyllableSegment seg = new SyllableSegment();
                seg.spanId = "s-" + w;
                seg.text = words[w];
                seg.sourceText = words[w];
                seg.startMs = line.startMs + w * step;
                seg.endMs = seg.startMs + step;
                seg.canonicalStartCp = cpCursor;
                cpCursor += words[w].codePointCount(0, words[w].length());
                seg.canonicalEndCp = cpCursor;
                if (w + 1 < words.length) {
                    seg.boundaryAfter = true;
                    seg.boundaryProvenance = "whitespace";
                    cpCursor++;
                }
                line.syllables.add(seg);
            }
            return;
        }
        // CJK word-synced lyrics typically arrive as 1-2 character timed spans.
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < line.text.length(); ) {
            int cp = line.text.codePointAt(i);
            int len = Character.charCount(cp);
            if (!Character.isWhitespace(cp)) {
                parts.add(line.text.substring(i, i + len));
            }
            i += len;
        }
        long step = Math.max(80L, (line.endMs - line.startMs) / Math.max(1, parts.size()));
        int cpCursor = 0;
        for (int s = 0; s < parts.size(); s++) {
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = "c-" + s;
            seg.text = parts.get(s);
            seg.sourceText = parts.get(s);
            seg.startMs = line.startMs + s * step;
            seg.endMs = seg.startMs + step;
            seg.canonicalStartCp = cpCursor;
            cpCursor += parts.get(s).codePointCount(0, parts.get(s).length());
            seg.canonicalEndCp = cpCursor;
            line.syllables.add(seg);
        }
    }

    private static List<String> loadDistinctMandarinLines(int count) throws Exception {
        JsonObject fixture = readJsonResource("/mandarin/eza-rev3-parity.json");
        JsonArray cases = fixture.getAsJsonArray("cases");
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < cases.size() && out.size() < count; i++) {
            String src = cases.get(i).getAsJsonObject().get("source").getAsString();
            if (!src.contains("\n") && src.length() >= 4) out.add(src);
        }
        while (out.size() < count) out.add(out.get(out.size() % Math.max(1, out.size())));
        return out;
    }

    private static List<String> loadMandarinSongLines48() throws Exception {
        // Realistic song structure: 16 unique verse lines + 8-line chorus repeated 3x + 8-line bridge = 48 lines.
        List<String> pool = loadDistinctMandarinLines(32);
        List<String> song = new ArrayList<>(48);
        for (int i = 0; i < 8; i++) song.add(pool.get(i));       // verse 1
        for (int i = 8; i < 16; i++) song.add(pool.get(i));      // chorus 1
        for (int i = 16; i < 24; i++) song.add(pool.get(i));     // verse 2
        for (int i = 8; i < 16; i++) song.add(pool.get(i));      // chorus 2 (repeat)
        for (int i = 24; i < 32; i++) song.add(pool.get(i));     // bridge
        for (int i = 8; i < 16; i++) song.add(pool.get(i));      // chorus 3 (repeat)
        return song;
    }

    private static List<String> loadCantoneseSongLines48() throws Exception {
        JsonObject fixture = readJsonResource("/cantonese/eza-canto-rev2-parity.json");
        List<String> pool = new ArrayList<>();
        if (fixture.has("lines")) {
            for (JsonElement el : fixture.getAsJsonArray("lines")) {
                String src = el.getAsJsonObject().get("source").getAsString();
                if (src.length() >= 4) pool.add(src);
            }
        }
        if (pool.size() < 24) {
            String[] fallback = {
                    "今天我寒夜裡看雪飄過", "懷著冷卻了的心窩漂遠方", "風雨裡追趕霧裡分不清影蹤", "天空海闊你與我可會變",
                    "多少次迎著冷眼與嘲笑", "從沒有放棄過心中的理想", "一剎那恍惚若有所失的感覺", "不知不覺已變淡心裡愛",
                    "原諒我這一生不羈放縱愛自由", "也會怕有一天會跌倒", "背棄了理想誰人都可以", "哪會怕有一天只你共我",
                    "仍然自由自我永遠高唱我歌", "走遍千里仍然夢想不滅", "歲月無聲消逝在風雨裡面", "忘掉過去的痛楚再出發",
                    "誰明白我心裡所想的願望", "每晚望著星空默默地祈禱", "願這首歌陪伴你走過長夜", "明天醒來世界會更美麗",
                    "留住這一刻不要輕易放手", "縱使前路漫長也不曾回頭", "心中那團火從未熄滅過", "與你並肩走過每一個春秋"
            };
            Collections.addAll(pool, fallback);
        }
        List<String> song = new ArrayList<>(48);
        for (int i = 0; i < 8; i++) song.add(pool.get(i % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        for (int i = 16; i < 24; i++) song.add(pool.get(i % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        for (int i = 0; i < 8; i++) song.add(pool.get((i + 4) % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        return song;
    }

    private static List<List<String>> buildChineseGuessCorpus20() throws Exception {
        List<String> mandoPool = loadDistinctMandarinLines(60);
        List<String> cantoPool = loadCantoneseSongLines48();
        List<List<String>> songs = new ArrayList<>(20);
        for (int s = 0; s < 10; s++) {
            List<String> mSong = new ArrayList<>(40);
            for (int i = 0; i < 40; i++) mSong.add(mandoPool.get((s * 5 + i) % mandoPool.size()));
            songs.add(mSong);
            List<String> cSong = new ArrayList<>(40);
            for (int i = 0; i < 40; i++) cSong.add(cantoPool.get((s * 3 + i) % cantoPool.size()));
            songs.add(cSong);
        }
        return songs;
    }

    private static List<String> loadJapaneseSongLines48() throws Exception {
        JsonObject fixture = readJsonResource("/japanese-reading-policy/japanese-conformance-v1.json");
        JsonArray cases = fixture.getAsJsonArray("cases");
        List<String> pool = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            String input = cases.get(i).getAsJsonObject().get("input").getAsString();
            if (input.length() >= 4) pool.add(input);
        }
        // Ensure some longer multi-clause lines and 明日の lines for provider furigana path
        pool.add("明日の空を見上げて君の名を呼んだ");
        pool.add("言葉にした時 君は静かに笑った");
        pool.add("響めき煌めきと君も夜を越えていく");
        pool.add("壊れたよこの世界で僕らは夢を見る");
        List<String> song = new ArrayList<>(48);
        for (int i = 0; i < 8; i++) song.add(pool.get(i % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        for (int i = 16; i < 24; i++) song.add(pool.get(i % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        for (int i = 24; i < 32; i++) song.add(pool.get(i % pool.size()));
        for (int i = 8; i < 16; i++) song.add(pool.get(i % pool.size()));
        return song;
    }

    private static List<String> loadKoreanSongLines48() {
        String[] unique = {
                "오늘 밤 하늘에 빛나는 별빛을 보며",
                "국물 맛이 좋아서 같이 먹었어",
                "신라의 달밤에 걷고 싶었던 그 길",
                "한국어 발음 규칙을 자연스럽게 읽어줘",
                "사랑한다는 말 한마디 전하지 못했어",
                "햇빛이 비추는 창가에 앉아 기다려",
                "시간이 흘러도 잊지 못할 기억들",
                "우리 함께 걸었던 그 거리를 기억해",
                "바람이 불어오는 곳으로 떠나고 싶어",
                "마음속 깊이 간직해 둔 작은 소원",
                "어둠이 내려도 네가 있어 괜찮아",
                "끝없이 펼쳐진 바다를 향해 달려가",
                "작은 꽃잎 하나가 손등 위에 떨어져",
                "다시 만날 그날까지 안녕이라 말해줘",
                "차가운 겨울 지나 따뜻한 봄이 오면",
                "노래가 멈추지 않는 이 밤을 기억해",
                "눈을 감으면 선명하게 떠오르는 얼굴",
                "멀리 떨어져 있어도 마음은 하나야",
                "하루가 저물어 가는 노을빛 아래서",
                "기적처럼 다가온 너의 따뜻한 미소",
                "조금 느려도 괜찮아 천천히 걸어가자",
                "빛바랜 사진 속에 남아있는 우리",
                "새벽 공기를 마시며 새로운 시작을",
                "영원히 변치 않을 약속을 노래할게"
        };
        List<String> song = new ArrayList<>(48);
        for (int i = 0; i < 8; i++) song.add(unique[i]);
        for (int i = 8; i < 16; i++) song.add(unique[i]);
        for (int i = 16; i < 24; i++) song.add(unique[i]);
        for (int i = 8; i < 16; i++) song.add(unique[i]);
        for (int i = 0; i < 8; i++) song.add(unique[(i + 12) % unique.length]);
        for (int i = 8; i < 16; i++) song.add(unique[i]);
        return song;
    }

    private static List<String> buildEnglishLines60() {
        String[] sample = {
                "Midnight echoes across the quiet city streets tonight",
                "Holding on to every melody before the morning light",
                "Dancing through the neon shadows underneath the silver rain",
                "Waiting for the chorus rising softly once again",
                "Every heartbeat keeps the rhythm moving through the dark",
                "Chasing distant constellations glowing like a spark"
        };
        List<String> lines = new ArrayList<>(60);
        for (int i = 0; i < 60; i++) lines.add(sample[i % sample.length]);
        return lines;
    }

    private static String buildSpicySyllablePayloadJson(int lineCount, int wordsPerLine) {
        StringBuilder sb = new StringBuilder(lineCount * wordsPerLine * 90);
        sb.append("{\"Type\":\"Syllable\",\"Language\":\"en\",\"StartTime\":1.0,\"Content\":[");
        double t = 1.0;
        for (int i = 0; i < lineCount; i++) {
            if (i > 0) sb.append(',');
            double lineStart = t;
            double lineEnd = t + wordsPerLine * 0.28;
            sb.append("{\"Type\":\"Vocal\",\"OppositeAligned\":").append(i % 4 == 3)
                    .append(",\"Lead\":{\"StartTime\":").append(String.format(Locale.ROOT, "%.3f", lineStart))
                    .append(",\"EndTime\":").append(String.format(Locale.ROOT, "%.3f", lineEnd))
                    .append(",\"Syllables\":[");
            for (int w = 0; w < wordsPerLine; w++) {
                if (w > 0) sb.append(',');
                double ws = lineStart + w * 0.28;
                double we = ws + 0.26;
                sb.append("{\"Text\":\"word").append(w)
                        .append("\",\"StartTime\":").append(String.format(Locale.ROOT, "%.3f", ws))
                        .append(",\"EndTime\":").append(String.format(Locale.ROOT, "%.3f", we))
                        .append(",\"IsPartOfWord\":false}");
            }
            sb.append("]}}");
            t = lineEnd + 0.35;
        }
        sb.append("]}");
        return sb.toString();
    }

    private static Object invokeHook(XposedInterface.Hooker hook, Method executable, ResponseBody body) throws Exception {
        try {
            return hook.intercept((XposedInterface.Chain) proxy(XposedInterface.Chain.class,
                    (p, op, args) -> {
                        switch (op.getName()) {
                            case "getExecutable": return executable;
                            case "getThisObject": return body;
                            case "getArgs": return Collections.emptyList();
                            case "proceed":
                                try { return executable.invoke(body); }
                                catch (InvocationTargetException failure) { throw failure.getCause(); }
                            default: throw new AssertionError(op);
                        }
                    }));
        } catch (Throwable t) {
            if (t instanceof Exception) throw (Exception) t;
            throw new RuntimeException(t);
        }
    }

    private static Object proxy(Class<?> type, InvocationHandler handler) {
        return Proxy.newProxyInstance(PerformanceBenchmarkTest.class.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        try (InputStream in = PerformanceBenchmarkTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("missing resource " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static JsonObject readJsonResource(String path) throws IOException {
        try (InputStream in = PerformanceBenchmarkTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("missing resource " + path);
            try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    private static final class DirectExecutorService extends AbstractExecutorService {
        private volatile boolean shutdown;
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() { shutdown = true; return Collections.emptyList(); }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
        @Override public void execute(Runnable command) { command.run(); }
    }
}
