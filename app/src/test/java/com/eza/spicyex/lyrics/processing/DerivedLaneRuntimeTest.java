package com.eza.spicyex.lyrics.processing;

import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ai.AiChunkFailure;
import com.eza.spicyex.lyrics.ai.AiFailureReason;
import com.eza.spicyex.lyrics.ai.AiSettings;
import com.eza.spicyex.lyrics.ai.AiTestOutcomes;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerKind;
import com.eza.spicyex.settings.AiCredentialStore;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.testsupport.FakeAndroidContext;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DerivedLaneRuntimeTest {
    private static LyricsDocument sampleDocument() {
        LyricsDocument doc = new LyricsDocument();
        doc.trackId = "track-runtime-test";
        LyricsLine line = new LyricsLine();
        line.text = "こんにちは";
        line.startMs = 0;
        line.endMs = 2000;
        doc.lines.add(line);
        return doc;
    }

    private static AiSettings testSettings(FakeAndroidContext context) {
        return new AiSettings(new SettingsStore(context), new AiCredentialStore(context, null));
    }

    @Test
    public void beginAndRetireCancelsPreviousTagAndRetiresOlderRun() {
        FakeAndroidContext context = new FakeAndroidContext();
        List<String> cancelled = new ArrayList<>();
        DerivedLaneRuntime runtime = new DerivedLaneRuntime(
                context, null, LayerKind.SOUND, "[Test]", "ai_sound", "ai reading",
                Runnable::run, ctx -> testSettings(context), (http, tag) -> cancelled.add(tag));

        LyricsDocument doc = sampleDocument();
        DerivedLayerRun first = runtime.beginAndRetire(doc);
        assertTrue(first.isNewest());
        assertTrue(cancelled.isEmpty());

        DerivedLayerRun second = runtime.beginAndRetire(doc);
        assertFalse(first.isNewest());
        assertTrue(second.isNewest());
        assertEquals(1, cancelled.size());
        assertEquals(first.tag, cancelled.get(0));
    }

    @Test
    public void cancelActiveAbortsAiSignalAndCancelsActiveTagWithoutAffectingOtherLanes() {
        FakeAndroidContext context = new FakeAndroidContext();
        List<String> soundCancelled = new ArrayList<>();
        List<String> meaningCancelled = new ArrayList<>();
        DerivedLaneRuntime sound = new DerivedLaneRuntime(
                context, null, LayerKind.SOUND, "[Sound]", "ai_sound", "ai reading",
                Runnable::run, ctx -> testSettings(context), (http, tag) -> soundCancelled.add(tag));
        DerivedLaneRuntime meaning = new DerivedLaneRuntime(
                context, null, LayerKind.MEANING, "[Meaning]", "ai_meaning", "ai translation",
                Runnable::run, ctx -> testSettings(context), (http, tag) -> meaningCancelled.add(tag));

        LyricsDocument doc = sampleDocument();
        DerivedLayerRun soundRun = sound.beginAndRetire(doc);
        DerivedLayerRun meaningRun = meaning.beginAndRetire(doc);
        DerivedLaneRuntime.AiAttempt soundAttempt = sound.beginAiAttempt(soundRun, "openrouter", true);
        DerivedLaneRuntime.AiAttempt meaningAttempt = meaning.beginAiAttempt(meaningRun, "openrouter", false);

        assertNotNull(soundAttempt.monitor);
        assertNull(meaningAttempt.monitor);

        sound.cancelActive();
        assertFalse(soundRun.isNewest());
        assertTrue(soundAttempt.signal.isAborted());
        assertEquals(1, soundCancelled.size());
        assertEquals(soundRun.tag, soundCancelled.get(0));

        // Meaning lane stays completely untouched.
        assertTrue(meaningRun.isNewest());
        assertFalse(meaningAttempt.signal.isAborted());
        assertTrue(meaningCancelled.isEmpty());
    }

    @Test
    public void settleAiOutcomeAndRuntimeFailureReturnExpectedLayerFailures() {
        FakeAndroidContext context = new FakeAndroidContext();
        DerivedLaneRuntime runtime = new DerivedLaneRuntime(
                context, null, LayerKind.MEANING, "[Meaning]", "ai_meaning", "ai translation",
                Runnable::run, ctx -> testSettings(context), (http, tag) -> {});

        DerivedLayerRun run = runtime.beginAndRetire(sampleDocument());
        LayerFailure settledFailure = runtime.settleAiOutcome(run,
                AiTestOutcomes.failed(new AiChunkFailure(AiFailureReason.RATE_LIMITED, 429, "http-429"), true));
        assertEquals(LayerFailure.Reason.RATE_LIMITED, settledFailure.reason);
        assertEquals(429, settledFailure.httpStatus);
        assertEquals("rate_limited", settledFailure.aiFailureToken);
        assertEquals(LayerFailure.NONE, runtime.settleAiOutcome(run, AiTestOutcomes.completed(true)));
        assertEquals(LayerFailure.NONE, runtime.settleAiOutcome(run, AiTestOutcomes.reused()));
        assertEquals(LayerFailure.NONE, runtime.settleAiOutcome(run, AiTestOutcomes.cancelled("track_change")));
        assertEquals(LayerFailure.NONE, runtime.settleAiOutcome(run, AiTestOutcomes.nothingToDo()));
        assertEquals(LayerFailure.NONE, runtime.settleAiOutcome(run, null));

        runtime.onAiCancelled(run);
        LayerFailure runtimeFailure = runtime.onAiRuntimeFailure(run, new IllegalStateException("boom"));
        assertEquals(LayerFailure.Reason.UNAVAILABLE, runtimeFailure.reason);
        assertEquals("runtime_unavailable", runtimeFailure.aiFailureToken);
    }

    @Test
    public void postDropsActionsOnceRunIsRetired() {
        FakeAndroidContext context = new FakeAndroidContext();
        DerivedLaneRuntime runtime = new DerivedLaneRuntime(
                context, null, LayerKind.SOUND, "[Sound]", "ai_sound", "ai reading",
                Runnable::run, ctx -> testSettings(context), (http, tag) -> {});

        LyricsDocument doc = sampleDocument();
        DerivedLayerRun run = runtime.beginAndRetire(doc);
        AtomicInteger calls = new AtomicInteger();

        runtime.post(run, "id", 1, doc, (id, gen, snap) -> true, calls::incrementAndGet);
        assertEquals(1, calls.get());

        runtime.cancelActive();
        runtime.post(run, "id", 1, doc, (id, gen, snap) -> true, calls::incrementAndGet);
        assertEquals(1, calls.get());
    }
}
