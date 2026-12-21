package com.eza.spicyex.auto;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regression tests for multi-card Cielo media pager ownership and swipe stability. */
public class AutoMediaModelsTest {

    private static final class FakeModel {
        String pkg;

        FakeModel(String pkg) {
            this.pkg = pkg;
        }
    }

    private static boolean isSpotify(Object model) {
        return model instanceof FakeModel && "com.spotify.music".equals(((FakeModel) model).pkg);
    }

    @Test
    public void singleCardTracksAppSwitchesAndPartialRecompose() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel shared = new FakeModel("com.spotify.music");
        Object entryScope = new Object();
        Object slotScope = new Object();
        Object interaction = new Object();

        models.onComposeEnter(shared, true, entryScope);
        assertTrue(models.isCardSpotify(slotScope, interaction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();

        assertEquals(1, models.liveModelCount());
        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, true));
        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, false));
        // Partial recomposition outside mediaComposeEntry still resolves the card owner.
        assertTrue(models.isCardSpotify(slotScope, interaction, AutoMediaModelsTest::isSpotify));
        // Unbound scope on a single-card host falls back to the sole model.
        assertTrue(models.isCardSpotify(new Object(), null, AutoMediaModelsTest::isSpotify));

        shared.pkg = "com.google.android.apps.youtube.music";
        assertFalse(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, false));
        assertFalse(models.isCardSpotify(slotScope, interaction, AutoMediaModelsTest::isSpotify));
    }

    @Test
    public void multiCardPagerSwipeBackDoesNotLetAdjacentNonSpotifyCardClobberSpotify() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel spotify = new FakeModel("com.spotify.music");
        FakeModel youtube = new FakeModel("com.google.android.youtube");
        Object spEntry = new Object(), ytEntry = new Object();
        Object spSlot = new Object(), ytSlot = new Object();
        Object spInteraction = new Object(), ytInteraction = new Object();

        // Initial composition on page 0 (Spotify).
        models.onComposeEnter(spotify, true, spEntry);
        assertTrue(models.isCardSpotify(spSlot, spInteraction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();
        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, true));

        // Swipe to page 1 (YouTube): Spotify becomes unselected, YouTube becomes selected.
        models.onComposeEnter(spotify, false, spEntry);
        assertTrue(models.isCardSpotify(spSlot, spInteraction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();

        models.onComposeEnter(youtube, true, ytEntry);
        assertFalse(models.isCardSpotify(ytSlot, ytInteraction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();

        assertEquals(2, models.liveModelCount());
        // While Spotify still plays in background, global takeover stays alive (no swipe flicker),
        // while YouTube's own card stays strictly native.
        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, true));
        assertFalse(models.isCardSpotify(ytSlot, ytInteraction, AutoMediaModelsTest::isSpotify));
        assertTrue(models.isCardSpotify(spSlot, spInteraction, AutoMediaModelsTest::isSpotify));

        // Swipe back to page 0 (Spotify): Lazy pager composes index 0 (selected=true), then
        // index 1 (selected=false). Index 1 running last must NOT clobber Spotify selection.
        models.onComposeEnter(spotify, true, spEntry);
        assertTrue(models.isCardSpotify(spSlot, spInteraction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();

        models.onComposeEnter(youtube, false, ytEntry);
        assertFalse(models.isCardSpotify(ytSlot, ytInteraction, AutoMediaModelsTest::isSpotify));
        models.onComposeExit();

        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, true));
        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, false));
        assertTrue(models.isCardSpotify(spSlot, spInteraction, AutoMediaModelsTest::isSpotify));
        assertFalse(models.isCardSpotify(ytSlot, ytInteraction, AutoMediaModelsTest::isSpotify));
    }

    @Test
    public void multiCardPagerDropsGlobalTakeoverWhenUserPlaysAnotherCard() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel spotify = new FakeModel("com.spotify.music");
        FakeModel youtube = new FakeModel("com.google.android.youtube");

        models.onComposeEnter(spotify, false, new Object());
        models.onComposeExit();
        models.onComposeEnter(youtube, true, new Object());
        models.onComposeExit();

        // Spotify paused (e.g. YouTube took audio focus) while YouTube is the selected card.
        assertFalse(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, false));
    }

    @Test
    public void multiCardSuggestionsPageKeepsTakeoverOnlyWhileSpotifyPlays() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel spotify = new FakeModel("com.spotify.music");
        FakeModel youtube = new FakeModel("com.google.android.youtube");

        // Swiped to page 2 (Media Suggestions): neither media card is selected.
        models.onComposeEnter(spotify, false, new Object());
        models.onComposeExit();
        models.onComposeEnter(youtube, false, new Object());
        models.onComposeExit();

        assertTrue(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, true));
        assertFalse(models.isSpotifySelected(AutoMediaModelsTest::isSpotify, false));
    }

    @Test
    public void partialRecomposeUsesInteractionIdentityAndFailsClosedForUnknownMultiCardScope() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel spotify = new FakeModel("com.spotify.music");
        FakeModel youtube = new FakeModel("com.google.android.youtube");
        Object spSlot = new Object(), ytSlot = new Object();
        Object spInteraction = new Object(), ytInteraction = new Object();

        models.onComposeEnter(spotify, true, new Object());
        models.bindChild(spSlot, spInteraction);
        models.onComposeExit();

        models.onComposeEnter(youtube, false, new Object());
        models.bindChild(ytSlot, ytInteraction);
        models.onComposeExit();

        // New slot scope after layout branch switch still recovers owner via interaction source.
        assertTrue(models.isCardSpotify(new Object(), spInteraction, AutoMediaModelsTest::isSpotify));
        assertFalse(models.isCardSpotify(new Object(), ytInteraction, AutoMediaModelsTest::isSpotify));

        // Completely unknown child in a multi-card pager fails closed instead of hijacking.
        assertFalse(models.isCardSpotify(new Object(), new Object(), AutoMediaModelsTest::isSpotify));
    }

    @Test
    public void nestedArtworkOwnerPropagatesToCrossfadeContentWithoutLeaking() {
        AutoMediaModels models = new AutoMediaModels();
        FakeModel spotify = new FakeModel("com.spotify.music");
        FakeModel youtube = new FakeModel("com.google.android.youtube");
        Object spArtScope = new Object(), ytArtScope = new Object();
        Object spContentScope = new Object(), ytContentScope = new Object();

        models.onComposeEnter(spotify, true, new Object());
        models.bindChild(spArtScope, null);
        models.onComposeExit();

        models.onComposeEnter(youtube, false, new Object());
        models.bindChild(ytArtScope, null);
        models.onComposeExit();

        // Partial recomposition of mediaArtwork propagates its card owner into mediaArtworkContent.
        models.pushNestedOwner(models.bindChild(spArtScope, null));
        assertTrue(models.isCardSpotify(spContentScope, null, AutoMediaModelsTest::isSpotify));
        models.popNestedOwner();

        models.pushNestedOwner(models.bindChild(ytArtScope, null));
        assertFalse(models.isCardSpotify(ytContentScope, null, AutoMediaModelsTest::isSpotify));
        models.popNestedOwner();

        // Later direct recomposition of mediaArtworkContent retains its bound owner.
        assertTrue(models.isCardSpotify(spContentScope, null, AutoMediaModelsTest::isSpotify));
        assertFalse(models.isCardSpotify(ytContentScope, null, AutoMediaModelsTest::isSpotify));
    }
}
