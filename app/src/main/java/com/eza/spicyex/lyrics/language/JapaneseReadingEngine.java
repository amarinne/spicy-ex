package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.atilika.kuromoji.unidic.Tokenizer;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Owner of the full build's Japanese analysis resources.
 *
 * <p>The UniDic tokenizer and both JMdict tables are loaded lazily and can be dropped again under
 * memory pressure through {@link #trimMemory()}. This replaces the old static fields on
 * {@link SpicyJapaneseChineseProcessor}: the processor keeps its static API as a compatibility
 * wrapper, but residency now lives here and is reclaimable.
 *
 * <p>Persistent reading artifacts on disk are untouched by trimming; the next analysis reloads
 * from the packaged dictionaries.
 */
public final class JapaneseReadingEngine {
    private static volatile JapaneseReadingEngine shared;

    static {
        com.eza.spicyex.lyrics.session.LyricsMemoryPressure.addReclaimer(level -> {
            JapaneseReadingEngine current = shared;
            if (current != null) current.trimMemory();
        });
    }

    private volatile Tokenizer tokenizer;
    private volatile FuriganaTable jmdictFurigana;
    private volatile Map<String, String> jmdictPreferredReadings;
    /** Active analysis count. A trim never drops resources an analysis is still using. */
    private int activeUses;
    private boolean trimPending;
    private int tokenizerLoads;
    /** Test seam: fired each time {@link #tokenizer()} is consulted, before returning. */
    volatile Runnable tokenizerObserverForTest;

    private static volatile android.content.Context appContext;

    /**
     * Application context, used only to reach the extracted dictionary cache that
     * {@link MappedTokenizerBuilder} maps. A null one simply means the tokenizer loads the way it
     * always did.
     */
    public static void attachContext(android.content.Context context) {
        if (context == null) return;
        // Application#attach reaches this hook before the process has an application context, so
        // getApplicationContext() can be null. Storing that null would make MappedTokenizerBuilder
        // fall back to the packaged dictionaries the on-demand pack replaced, so keep the supplied
        // context instead — the same rule LanguageModelPack.attachContext already follows.
        android.content.Context applicationContext = context.getApplicationContext();
        appContext = applicationContext == null ? context : applicationContext;
    }

    public static JapaneseReadingEngine shared() {
        JapaneseReadingEngine local = shared;
        if (local != null) return local;
        synchronized (JapaneseReadingEngine.class) {
            if (shared == null) shared = new JapaneseReadingEngine();
            return shared;
        }
    }

    /**
     * Marks the start of one analysis that may touch the tokenizer or dictionaries.
     *
     * <p>{@link #trimMemory()} defers its release while any use is active, so a memory callback
     * racing with processing cannot force a second resource load for interleaved work.
     */
    void beginUse() {
        synchronized (this) {
            activeUses++;
        }
    }

    /** Ends one analysis; a deferred trim releases resources when the last use ends. */
    void endUse() {
        synchronized (this) {
            if (activeUses > 0) activeUses--;
            if (activeUses == 0 && trimPending) clearLocked();
        }
    }

    /** UniDic tokenizer, built on first use. */
    public Tokenizer tokenizer() {
        Runnable observer = tokenizerObserverForTest;
        if (observer != null) observer.run();
        Tokenizer local = tokenizer;
        if (local != null) return local;
        synchronized (this) {
            if (tokenizer == null) {
                tokenizer = MappedTokenizerBuilder.build(appContext);
                tokenizerLoads++;
            }
            return tokenizer;
        }
    }

    /** Exposed for tests: how many times the tokenizer was constructed. */
    int tokenizerLoadsForTest() {
        synchronized (this) {
            return tokenizerLoads;
        }
    }

    /** Exposed for tests: how many analyses currently hold a resource lease. */
    public int activeUsesForTest() {
        synchronized (this) {
            return activeUses;
        }
    }

    /** Exposed for tests: lets a JVM test fail an analysis while its resource lease is held. */
    public void setTokenizerObserverForTest(Runnable observer) {
        tokenizerObserverForTest = observer;
    }

    /** JMdict furigana span table, loaded only when decomposition needs it. */
    public FuriganaTable jmdictFurigana() {
        FuriganaTable local = jmdictFurigana;
        if (local != null) return local;
        synchronized (this) {
            if (jmdictFurigana == null) jmdictFurigana = loadJmdictFurigana();
            return jmdictFurigana;
        }
    }

    /** JMdict preferred readings, loaded only when the preferred-reading fallback is reached. */
    public Map<String, String> jmdictPreferredReadings() {
        Map<String, String> local = jmdictPreferredReadings;
        if (local != null) return local;
        synchronized (this) {
            if (jmdictPreferredReadings == null) {
                jmdictPreferredReadings = loadJmdictPreferredReadings();
            }
            return jmdictPreferredReadings;
        }
    }

    /** Releases the tokenizer and dictionary tables when no analysis is using them. */
    public void trimMemory() {
        synchronized (this) {
            if (activeUses > 0) {
                // Defer: the resident resources stay available to every analysis still running.
                trimPending = true;
                return;
            }
            clearLocked();
        }
    }

    private void clearLocked() {
        tokenizer = null;
        jmdictFurigana = null;
        jmdictPreferredReadings = null;
        trimPending = false;
    }

    private static FuriganaTable loadJmdictFurigana() {
        // JmdictFurigana holds ~234k entries, ~586k segments, ~2.8M key chars, ~1.4M reading chars.
        FuriganaTable.Builder out = new FuriganaTable.Builder(240_000, 600_000, 3_000_000, 1_500_000);
        try (InputStream in = LanguageModelPack.openOrClasspath(
                "jmdict/JmdictFurigana.txt.gz", "/jmdict/JmdictFurigana.txt.gz")) {
            if (in == null) return out.build();
            try (InputStreamReader reader = new InputStreamReader(
                    new GZIPInputStream(in, 65_536), StandardCharsets.UTF_8)) {
                char[] buf = new char[65_536];
                int carry = 0;
                int read;
                while ((read = reader.read(buf, carry, buf.length - carry)) >= 0) {
                    int total = carry + read;
                    int lineStart = 0;
                    for (int i = 0; i < total; i++) {
                        if (buf[i] != '\n') continue;
                        int lineEnd = i;
                        if (lineEnd > lineStart && buf[lineEnd - 1] == '\r') lineEnd--;
                        if (lineEnd > lineStart) out.addLine(buf, lineStart, lineEnd);
                        lineStart = i + 1;
                    }
                    carry = total - lineStart;
                    if (carry > 0) {
                        if (carry == buf.length) {
                            char[] grown = new char[buf.length << 1];
                            System.arraycopy(buf, 0, grown, 0, carry);
                            buf = grown;
                        } else if (lineStart > 0) {
                            System.arraycopy(buf, lineStart, buf, 0, carry);
                        }
                    }
                }
                if (carry > 0) {
                    int lineEnd = carry;
                    if (buf[lineEnd - 1] == '\r') lineEnd--;
                    if (lineEnd > 0) out.addLine(buf, 0, lineEnd);
                }
            }
        } catch (Throwable ignored) {
        }
        return out.build();
    }

    private static Map<String, String> loadJmdictPreferredReadings() {
        HashMap<String, String> out = new HashMap<>(4096);
        readJmdict("JmdictPreferredReadings.txt.gz", line -> {
            int separator = line.indexOf('|');
            if (separator <= 0 || separator >= line.length() - 1) return;
            out.put(Kana.toHiragana(line.substring(0, separator)),
                    Kana.toHiragana(line.substring(separator + 1)));
        });
        return out;
    }

    /** Feeds each line of a gzipped JMdict table from the language model pack, BOM stripped. A
     *  missing pack or a damaged file just yields fewer (or no) lines. */
    private static void readJmdict(String name, Consumer<String> onLine) {
        try (InputStream in = LanguageModelPack.openOrClasspath("jmdict/" + name, "/jmdict/" + name)) {
            if (in == null) return;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new GZIPInputStream(in, 65_536), StandardCharsets.UTF_8), 65_536)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                    onLine.accept(line);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static List<JapaneseReading.FuriganaSegment> parseJmdictSpanSpec(String spec) {
        ArrayList<JapaneseReading.FuriganaSegment> segments = new ArrayList<>();
        if (spec == null || spec.trim().isEmpty()) return segments;
        String[] parts = spec.split(";");
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) continue;
            int colon = part.indexOf(':');
            if (colon <= 0 || colon >= part.length() - 1) continue;
            String range = part.substring(0, colon);
            String reading = Kana.toHiragana(part.substring(colon + 1));
            int dash = range.indexOf('-');
            try {
                int start;
                int end;
                if (dash > 0) {
                    start = Integer.parseInt(range.substring(0, dash));
                    end = Integer.parseInt(range.substring(dash + 1)) + 1;
                } else {
                    start = Integer.parseInt(range);
                    end = start + 1;
                }
                if (start >= 0 && end > start && !reading.isEmpty()) {
                    segments.add(new JapaneseReading.FuriganaSegment(start, end, reading));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return segments;
    }

}
