package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.providers.LyricsParser;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.CanonicalRow;
import com.eza.spicyex.lyrics.session.Digests;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Parity and edge-case tests for hot-runtime springs, grouping caches, digests, and streaming parse. */
public class HotRuntimeParityTest {

    @Test
    public void fastSpringMatchesReferenceSpringAcrossAllDampingRegimes() {
        float[][] configs = {
                {0.42f, 1.85f, 1.0f},   // critically damped (d == 1)
                {0.95f, 2.2f, 0.85f},   // underdamped (d < 1)
                {1.0f, 0.88f, 0.64f},   // Apple word scale (d < 1)
                {0.0f, 1.3f, 0.7f},     // Apple word Y (d < 1)
                {0.5f, 2.0f, 1.35f},    // overdamped (d > 1)
        };
        float[] goals = {1.0f, 0.38f, 1.05f, 1.05f, -0.07f, 0.0f};
        float[] dts = {1f / 120f, 1f / 120f, 1f / 60f, 0.001f, 0.08f, 1f / 120f};

        for (float[] cfg : configs) {
            Spring ref = new Spring(cfg[0], cfg[1], cfg[2]);
            Spring fast = new LyricsLineViewState.FastSpring(cfg[0], cfg[1], cfg[2]);
            for (int step = 0; step < 300; step++) {
                float goal = goals[step % goals.length];
                float dt = dts[(step / 50) % dts.length];
                ref.setGoal(goal);
                fast.setGoal(goal);
                float rPos = ref.step(dt);
                float fPos = fast.step(dt);
                assertEquals("pos mismatch at step " + step, rPos, fPos, 1e-6f);
                assertEquals("vel mismatch at step " + step, ref.velocity(), fast.velocity(), 1e-6f);
                assertEquals("rest mismatch at step " + step,
                        ref.isAtRest(0.0025f, 0.0025f), fast.isAtRest(0.0025f, 0.0025f));
            }
            ref.snap(0.75f);
            fast.snap(0.75f);
            assertEquals(ref.step(1f / 120f), fast.step(1f / 120f), 0f);
            ref.nudgePosition(0.1f);
            fast.nudgePosition(0.1f);
            ref.nudgeVelocity(-0.5f);
            fast.nudgeVelocity(-0.5f);
            ref.shift(0.2f);
            fast.shift(0.2f);
            assertEquals(ref.step(1f / 120f), fast.step(1f / 120f), 1e-6f);
        }
    }

    @Test
    public void lineAnimationStateReusesSameLineAndIsolatesDifferentLines() {
        AppliedLine a = new AppliedLine();
        a.startMs = 1000L;
        a.endMs = 3000L;
        AppliedLine b = new AppliedLine();
        b.startMs = 4000L;
        b.endMs = 6000L;

        LyricsLineAnimationState first = LyricsLineAnimationState.forLine(a, 1500L, true, true, true, true);
        LyricsLineAnimationState second = LyricsLineAnimationState.forLine(a, 2000L, true, true, true, true);
        LyricsLineAnimationState other = LyricsLineAnimationState.forLine(b, 2000L, true, true, true, true);

        assertSame(first, second);
        assertNotSame(first, other);
        assertTrue(second.active);
        assertFalse(other.active);
        float expectedEased = LyricAnimations.easeSinOut(0.5f);
        assertEquals(expectedEased * expectedEased, second.glowTarget, 1e-6f);
        assertEquals(0.42f + 0.58f * expectedEased * expectedEased, second.brightnessTarget, 1e-6f);
        assertEquals(1.0f + 0.05f * expectedEased, second.scaleTarget, 1e-6f);
    }

    @Test
    public void streamingSha256MatchesStringSha256AcrossEdgeCases() {
        String[] samples = {
                "",
                "ascii-1234567890",
                "日本語と中文と한국어 and café",
                "emoji 🎵🎶🌟 paired surrogates",
                "lone high \uD83D and lone low \uDE00",
                new String(new char[3000]).replace('\0', 'あ')
        };
        for (String sample : samples) {
            String viaStream = Digests.startSha256()
                    .text(sample)
                    .sep('\u001f')
                    .number(Long.MIN_VALUE)
                    .sep('\u001f')
                    .number(-42L)
                    .sep('\u001f')
                    .number(0L)
                    .sep('\u001f')
                    .number(123456789012345L)
                    .finishHex();
            String expected = Digests.sha256(sample + "\u001f" + Long.MIN_VALUE + "\u001f-42\u001f0\u001f123456789012345");
            assertEquals(expected, viaStream);
        }
        assertEquals("r0#" + Digests.shortHash("hello"), CanonicalRow.rowId(0, "hello"));
        assertEquals("r42#" + Digests.shortHash("世界🎵"), CanonicalRow.rowId(42, "世界🎵"));
        assertEquals("r1234#" + Digests.shortHash(""), CanonicalRow.rowId(1234, ""));
    }

    @Test
    public void streamingSpicySyllableParserMatchesAstFallback() {
        String payload = "{\"Type\":\"Syllable\",\"Language\":\"en\",\"StartTime\":1.0,"
                + "\"source\":\"aml\",\"SongWriters\":[\"Alice\",\"Bob\",\"Charlie\"],"
                + "\"Content\":["
                + "{\"Type\":\"Vocal\",\"OppositeAligned\":true,"
                + "\"Lead\":{\"StartTime\":1.0,\"EndTime\":3.0,\"Syllables\":["
                + "{\"Text\":\"Hello\",\"StartTime\":1.0,\"EndTime\":1.8,\"IsPartOfWord\":false},"
                + "{\"Text\":\"world\",\"StartTime\":2.0,\"EndTime\":3.0,\"IsPartOfWord\":false}"
                + "]},\"Background\":[{\"StartTime\":2.1,\"EndTime\":2.9,\"Syllables\":["
                + "{\"Text\":\"oh\",\"StartTime\":2.1,\"EndTime\":2.9,\"IsPartOfWord\":false}"
                + "]}]},"
                + "{\"Type\":\"Interlude\",\"StartTime\":3.0,\"EndTime\":5.0}"
                + "]}";
        // Wrapping in queries forces the AST path; direct top-level object exercises streaming.
        String wrapped = "{\"queries\":[{\"operationId\":\"0\",\"result\":{\"httpStatus\":200,\"data\":"
                + payload + "}}]}";
        SpotifyTrack track = new SpotifyTrack("T", "A", "Al",
                "spotify:track:aaaaaaaaaaaaaaaaaaaaaa", 0L, "#000000", 0L, null, 120_000L, true);
        LyricsParser parser = new LyricsParser(null);
        LyricsDocument streamed = parser.parseSpicyLyrics(null, track, payload, false);
        LyricsDocument ast = parser.parseSpicyLyrics(null, track, wrapped, false);

        assertEquals(ast.type, streamed.type);
        assertEquals(ast.language, streamed.language);
        assertEquals(ast.provider, streamed.provider);
        assertEquals(ast.songWriters, streamed.songWriters);
        assertEquals(ast.startTimeMs, streamed.startTimeMs);
        assertEquals(CanonicalBase.fromDocument(track.uri, ast).digest,
                CanonicalBase.fromDocument(track.uri, streamed).digest);
        assertEquals(LyricsDocumentProcessor.publicationFingerprint(ast),
                LyricsDocumentProcessor.publicationFingerprint(streamed));
        assertTrue(LyricsDocumentProcessor.sameCanonicalBase(ast, streamed));
        assertEquals(ast.lines.size(), streamed.lines.size());
        assertEquals(1, streamed.lines.get(0).backgroundLines.size());
        assertEquals("oh", streamed.lines.get(0).backgroundLines.get(0).text);
    }

    @Test
    public void fastCanonicalMergeMatchesFallbackWhenLinesMatchOrDiffer() {
        LyricsDocument target = simpleDoc("Hello", "World");
        LyricsDocument source = simpleDoc("Hello", "World");
        source.lines.get(0).translatedText = "Xin chào";
        source.includesTranslation = true;

        assertEquals(LyricsDocumentProcessor.DerivedMergeResult.CHANGED,
                LyricsDocumentProcessor.mergeDerivedPublication(target, source));
        assertEquals("Xin chào", target.lines.get(0).translatedText);
        assertEquals(LyricsDocumentProcessor.DerivedMergeResult.UNCHANGED,
                LyricsDocumentProcessor.mergeDerivedPublication(target, source));

        LyricsDocument different = simpleDoc("Hello", "Other");
        assertEquals(LyricsDocumentProcessor.DerivedMergeResult.DIFFERENT_BASE,
                LyricsDocumentProcessor.mergeDerivedPublication(target, different));
    }

    private static LyricsDocument simpleDoc(String... lines) {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = "track1";
        doc.language = "en";
        doc.type = "Line";
        doc.durationMs = 60_000L;
        for (int i = 0; i < lines.length; i++) {
            LyricsLine l = new LyricsLine();
            l.text = lines[i];
            l.startMs = i * 2000L;
            l.endMs = l.startMs + 1800L;
            SyllableSegment seg = new SyllableSegment();
            seg.spanId = "s" + i;
            seg.text = lines[i];
            seg.startMs = l.startMs;
            seg.endMs = l.endMs;
            l.syllables = Collections.singletonList(seg);
            doc.lines.add(l);
        }
        return doc;
    }
}
