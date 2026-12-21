package com.eza.spicyex.lyrics.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.lyrics.session.LayerAuthority;
import com.eza.spicyex.lyrics.session.LayerFailure;
import com.eza.spicyex.lyrics.session.LayerProvenance;
import com.eza.spicyex.lyrics.session.CanonicalBase;
import com.eza.spicyex.lyrics.session.MeaningArtifact;
import com.eza.spicyex.lyrics.session.MeaningEntry;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashSet;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;

/**
 * The Google preview race table from the handover, settled one child at a time. Every row of the
 * display contract maps to one test here; if the state machine drifts from the table, a row fails.
 */
public final class MeaningPreviewRaceTest {

    private static MeaningArtifact artifact(String marker) {
        return new MeaningArtifact("digest", "config",
                new LayerProvenance(LayerAuthority.MACHINE, marker, "contract", 0L),
                Collections.singletonList(new MeaningEntry("row-" + marker, marker + " text", "en")),
                false);
    }

    private static final LayerFailure FAILURE =
            new LayerFailure(LayerFailure.Reason.SERVER_ERROR, "http_500", 500);

    @Test
    public void googleSuccessThenAiSuccessPublishesPreliminaryThenReplaces() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact google = artifact("google");
        MeaningArtifact ai = artifact("ai");

        MeaningPreviewRace.Outcome preliminary = race.onGoogleSettled(google);
        assertTrue(preliminary.preliminary);
        assertSame("the first Google settlement is offered as the preliminary", google,
                preliminary.artifact);

        MeaningPreviewRace.Outcome outcome = race.onAiSettled(ai, LayerFailure.NONE);
        assertTrue(outcome.terminal);
        assertEquals("AI remains display authority", "ai text",
                outcome.artifact.meaning("row-ai").text);
        assertEquals(LayerFailure.NONE, outcome.failure);
    }

    @Test
    public void partialGoogleCoverageStillPublishesAsPreview() {
        LyricsDocument document = new LyricsDocument();
        LyricsLine first = new LyricsLine();
        first.text = "один";
        LyricsLine second = new LyricsLine();
        second.text = "два";
        document.lines.add(first);
        document.lines.add(second);
        CanonicalBase base = CanonicalBase.fromDocument("track", document);
        MeaningArtifact partialGoogle = new MeaningArtifact(base.digest, "google-config",
                new LayerProvenance(LayerAuthority.MACHINE, "google", "contract", 0L),
                Collections.singletonList(new MeaningEntry(
                        base.rows.get(0).rowId, "one", "en")), true);
        MeaningPreviewRace race = new MeaningPreviewRace(base, new LinkedHashSet<>(
                java.util.Arrays.asList(base.rows.get(0).rowId, base.rows.get(1).rowId)));

        MeaningPreviewRace.Outcome preliminary = race.onGoogleSettled(partialGoogle);

        assertTrue(preliminary.preliminary);
        assertSame(partialGoogle, preliminary.artifact);
    }

    @Test
    public void aiFirstSuppressesLateGooglePublication() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact ai = artifact("ai");

        MeaningPreviewRace.Outcome outcome = race.onAiSettled(ai, LayerFailure.NONE);
        assertTrue(outcome.terminal);
        assertSame(ai, outcome.artifact);
        MeaningPreviewRace.Outcome late = race.onGoogleSettled(artifact("late"));
        assertFalse("AI success settled first: late Google must never be offered", late.terminal);
        assertFalse(late.preliminary);
    }

    @Test
    public void queuedGooglePublicationIsSuppressedWhenAiSettlesBeforeMainThreadRender() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact google = artifact("google");
        MeaningArtifact ai = artifact("ai");

        assertSame(google, race.onGoogleSettled(google).artifact);
        assertEquals(true, race.mayPublishPreliminary(google));
        race.onAiSettled(ai, LayerFailure.NONE);
        assertEquals("a queued callback must not regress completed AI", false,
                race.mayPublishPreliminary(google));
    }

    @Test
    public void googleSuccessThenAiFailureKeepsGoogleAndReportsTheFailure() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact google = artifact("google");

        assertSame(google, race.onGoogleSettled(google).artifact);

        MeaningPreviewRace.Outcome outcome = race.onAiSettled(null, FAILURE);
        assertTrue(outcome.terminal);
        assertSame("Google remains visible", google, outcome.artifact);
        assertEquals("the AI failure still travels for review/diagnostics", FAILURE,
                outcome.failure);
    }

    @Test
    public void aiFailureThenGoogleSuccessWaitsAndPublishesTheFallback() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact google = artifact("google");

        MeaningPreviewRace.Outcome waiting = race.onAiSettled(null, FAILURE);
        assertFalse("AI failure must wait for the in-flight Google child", waiting.terminal);
        assertFalse(waiting.preliminary);

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(google);
        assertTrue(outcome.terminal);
        assertSame(google, outcome.artifact);
        assertEquals(FAILURE, outcome.failure);
        assertFalse("Google may settle only once", race.onGoogleSettled(google).terminal);
        assertFalse("AI may settle only once", race.onAiSettled(null, FAILURE).terminal);
    }

    @Test
    public void aiFailureThenGoogleFailureWaitsAndCompletesWithoutOutput() {
        MeaningPreviewRace race = new MeaningPreviewRace();

        assertFalse(race.onAiSettled(null, FAILURE).terminal);

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(null);
        assertTrue(outcome.terminal);
        assertNull(outcome.artifact);
        assertEquals(FAILURE, outcome.failure);
    }

    @Test
    public void googleFailureDoesNotBlockOrPrecedeTheAiOutcome() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact ai = artifact("ai");

        MeaningPreviewRace.Outcome failedGoogle = race.onGoogleSettled(null);
        assertFalse("a failed Google offers nothing", failedGoogle.preliminary);
        MeaningPreviewRace.Outcome duplicate = race.onGoogleSettled(artifact("retry"));
        assertFalse("a second Google settlement cannot resurrect the preliminary",
                duplicate.preliminary);

        MeaningPreviewRace.Outcome outcome = race.onAiSettled(ai, LayerFailure.NONE);
        assertSame(ai, outcome.artifact);
        assertEquals(LayerFailure.NONE, outcome.failure);
    }

    @Test
    public void bothFailuresSettleOnceWithNothingToPublish() {
        MeaningPreviewRace race = new MeaningPreviewRace();

        assertFalse(race.onGoogleSettled(null).preliminary);

        MeaningPreviewRace.Outcome outcome = race.onAiSettled(null, FAILURE);
        assertTrue(outcome.terminal);
        assertNull("the original/provider baseline stays on screen", outcome.artifact);
        assertEquals(FAILURE, outcome.failure);
    }

    @Test
    public void aMissingAiArtifactWithNoFailureWaitsForGoogleThenCompletesHonestly() {
        MeaningPreviewRace race = new MeaningPreviewRace();

        MeaningPreviewRace.Outcome waiting = race.onAiSettled(null, null);
        assertFalse(waiting.terminal);

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(null);
        assertTrue(outcome.terminal);
        assertNull(outcome.artifact);
        assertEquals("nothing-to-do is not a failure", LayerFailure.NONE, outcome.failure);
    }

    @Test
    public void anAbandonedAiSideSilencesEveryLaterGooglePublication() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        race.abandonAi();

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(artifact("google"));
        assertFalse("no completion will ever follow, so Google must not publish", outcome.terminal);
        assertFalse(outcome.preliminary);
    }

    @Test
    public void streamedAiPartialSuppressesLateGooglePreliminaryButKeepsGoogleFallback() {
        MeaningPreviewRace race = new MeaningPreviewRace();
        MeaningArtifact google = artifact("google");

        assertTrue(race.mayPublishAiPartial());
        MeaningPreviewRace.Outcome lateGoogle = race.onGoogleSettled(google);
        assertFalse("late Google must not overwrite already-streamed AI rows",
                lateGoogle.preliminary);
        assertFalse(lateGoogle.terminal);

        MeaningPreviewRace.Outcome fallback = race.onAiSettled(null, FAILURE);
        assertTrue(fallback.terminal);
        assertSame("Google is still retained as fallback if AI later fails",
                google, fallback.artifact);
        assertEquals(FAILURE, fallback.failure);
    }

    @Test
    public void echoedNonEmptyAiBeforeGoogleWaitsAndFallsBackToCompleteGoogleWithFailure() {
        LyricsDocument document = new LyricsDocument();
        for (String text : new String[]{"один", "два", "три"}) {
            LyricsLine line = new LyricsLine();
            line.text = text;
            document.lines.add(line);
        }
        CanonicalBase base = CanonicalBase.fromDocument("track-echo", document);
        LinkedHashSet<String> required = new LinkedHashSet<>(java.util.Arrays.asList(
                base.rows.get(0).rowId, base.rows.get(1).rowId, base.rows.get(2).rowId));
        MeaningArtifact echoedAi = new MeaningArtifact(base.digest, "ai-config",
                new LayerProvenance(LayerAuthority.AI, "ai", "contract", 0L),
                java.util.Arrays.asList(
                        new MeaningEntry(base.rows.get(0).rowId, "один", "en"),
                        new MeaningEntry(base.rows.get(1).rowId, "два", "en"),
                        new MeaningEntry(base.rows.get(2).rowId, "три", "en")), false);
        MeaningArtifact completeGoogle = new MeaningArtifact(base.digest, "google-config",
                new LayerProvenance(LayerAuthority.MACHINE, "google", "contract", 0L),
                java.util.Arrays.asList(
                        new MeaningEntry(base.rows.get(0).rowId, "one", "en"),
                        new MeaningEntry(base.rows.get(1).rowId, "two", "en"),
                        new MeaningEntry(base.rows.get(2).rowId, "three", "en")), false);

        MeaningPreviewRace race = new MeaningPreviewRace(base, required);
        MeaningPreviewRace.Outcome waiting = race.onAiSettled(echoedAi, FAILURE);
        assertFalse("unusable echoed AI before Google must wait for Google", waiting.terminal);
        assertFalse(waiting.preliminary);

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(completeGoogle);
        assertTrue(outcome.terminal);
        assertSame(completeGoogle, outcome.artifact);
        assertEquals(FAILURE, outcome.failure);
    }

    @Test
    public void partialAiBeforeGoogleWaitsAndCompletesWithCompleteGoogleAndFailure() {
        LyricsDocument document = new LyricsDocument();
        for (String text : new String[]{"один", "два", "три"}) {
            LyricsLine line = new LyricsLine();
            line.text = text;
            document.lines.add(line);
        }
        CanonicalBase base = CanonicalBase.fromDocument("track-partial", document);
        LinkedHashSet<String> required = new LinkedHashSet<>(java.util.Arrays.asList(
                base.rows.get(0).rowId, base.rows.get(1).rowId, base.rows.get(2).rowId));
        MeaningArtifact partialAi = new MeaningArtifact(base.digest, "ai-config",
                new LayerProvenance(LayerAuthority.AI, "ai", "contract", 0L),
                Collections.singletonList(
                        new MeaningEntry(base.rows.get(0).rowId, "one", "en")), true);
        MeaningArtifact completeGoogle = new MeaningArtifact(base.digest, "google-config",
                new LayerProvenance(LayerAuthority.MACHINE, "google", "contract", 0L),
                java.util.Arrays.asList(
                        new MeaningEntry(base.rows.get(0).rowId, "one", "en"),
                        new MeaningEntry(base.rows.get(1).rowId, "two", "en"),
                        new MeaningEntry(base.rows.get(2).rowId, "three", "en")), false);

        MeaningPreviewRace race = new MeaningPreviewRace(base, required);
        MeaningPreviewRace.Outcome waiting = race.onAiSettled(partialAi, FAILURE);
        assertFalse("partial 1/3 AI before Google must wait for Google", waiting.terminal);
        assertFalse(waiting.preliminary);

        MeaningPreviewRace.Outcome outcome = race.onGoogleSettled(completeGoogle);
        assertTrue(outcome.terminal);
        assertSame(completeGoogle, outcome.artifact);
        assertEquals(FAILURE, outcome.failure);
    }
}
