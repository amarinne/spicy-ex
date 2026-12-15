package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.SpotifyTrack;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public class SpotifyCollectionActionTest {
    private static SpotifyTrack track(String uri, boolean saved) {
        return new SpotifyTrack("t", "a", "al", uri, 0, "", 0, null, 0, saved);
    }

    private static final class FakeSession implements SpotifyCollectionAction.Session {
        String packageName = "com.spotify.music";
        String trackUri;
        List<SpotifyCollectionAction.AdvertisedAction> actions;
        final AtomicReference<String> dispatched = new AtomicReference<>();

        @Override public String packageName() {
            return packageName;
        }

        @Override public String trackUri() {
            return trackUri;
        }

        @Override public List<SpotifyCollectionAction.AdvertisedAction> advertisedActions() {
            return actions;
        }

        @Override public boolean dispatch(String actionId) {
            dispatched.set(actionId);
            return true;
        }
    }

    private static SpotifyCollectionAction.AdvertisedAction action(String id, String label) {
        return new SpotifyCollectionAction.AdvertisedAction(id, label);
    }

    @Test
    public void onlyNonOffModesAreEnabled() {
        assertFalse(SpotifyCollectionAction.enabled("Off"));
        assertFalse(SpotifyCollectionAction.enabled("Plus"));
        assertTrue(SpotifyCollectionAction.enabled("Heart"));
        assertTrue(SpotifyCollectionAction.enabled("Star"));
        assertFalse(SpotifyCollectionAction.enabled("bogus"));
        assertFalse(SpotifyCollectionAction.enabled(null));
    }

    @Test
    public void offModeNeverDispatches() {
        FakeSession session = new FakeSession();
        session.trackUri = "spotify:track:abc";
        session.actions = Collections.singletonList(action("x", "Add to collection"));
        SpotifyTrack expected = track("spotify:track:abc", false);
        assertFalse(SpotifyCollectionAction.dispatch("Off", expected, () -> expected, () -> session));
        assertNull(session.dispatched.get());
    }

    @Test
    public void rejectsNonSongsAndMismatches() {
        FakeSession session = new FakeSession();
        session.trackUri = "spotify:track:abc";
        session.actions = Collections.singletonList(action("x", "Add to collection"));
        assertFalse(SpotifyCollectionAction.dispatch("Heart", track("spotify:episode:1", false),
                () -> track("spotify:episode:1", false), () -> session));
        assertFalse(SpotifyCollectionAction.dispatch("Heart", null, () -> null, () -> session));
        SpotifyTrack expected = track("spotify:track:abc", false);
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected,
                () -> track("spotify:track:other", false), () -> session));
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> null));
        session.packageName = "com.other.app";
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> session));
    }

    @Test
    public void requiresAdvertisedCollectionAction() {
        SpotifyTrack expected = track("spotify:track:abc", false);
        FakeSession session = new FakeSession();
        session.trackUri = "spotify:track:abc";
        session.actions = Collections.singletonList(action("play", "Play"));
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> session));
        session.actions = null;
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> session));
    }

    @Test
    public void dispatchesCollectionActionMatchedByIdOrLabel() {
        SpotifyTrack expected = track("spotify:track:abc", false);
        FakeSession byLabel = new FakeSession();
        byLabel.trackUri = "spotify:track:abc";
        byLabel.actions = Arrays.asList(action("play", "Play"),
                action("custom.add", "Add to Collection"));
        assertTrue(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> byLabel));
        assertEquals("custom.add", byLabel.dispatched.get());

        FakeSession byId = new FakeSession();
        byId.trackUri = "spotify:track:abc";
        byId.actions = Collections.singletonList(action("com.spotify.ADD_TO_COLLECTION", null));
        assertTrue(SpotifyCollectionAction.dispatch("Star", expected, () -> expected, () -> byId));
        assertEquals("com.spotify.ADD_TO_COLLECTION", byId.dispatched.get());
    }

    @Test
    public void abortsWhenTrackChangesBeforeDispatch() {
        SpotifyTrack expected = track("spotify:track:abc", false);
        FakeSession session = new FakeSession();
        session.trackUri = "spotify:track:abc";
        session.actions = Collections.singletonList(action("x", "collection"));
        Supplier<SpotifyTrack> flapping = new Supplier<SpotifyTrack>() {
            boolean first = true;

            @Override public SpotifyTrack get() {
                if (first) {
                    first = false;
                    return expected;
                }
                return track("spotify:track:abc", true);
            }
        };
        assertFalse(SpotifyCollectionAction.dispatch("Heart", expected, flapping, () -> session));
        assertNull(session.dispatched.get());
    }

    @Test
    public void everyRefusalNamesTheGuardThatRefused() {
        SpotifyTrack expected = track("spotify:track:abc", false);

        FakeSession session = new FakeSession();
        session.trackUri = "spotify:track:abc";
        session.actions = Collections.singletonList(action("x", "Add to collection"));

        assertEquals("mode_off", SpotifyCollectionAction.outcome(
                "Off", expected, () -> expected, () -> session).reason);
        assertEquals("not_a_song", SpotifyCollectionAction.outcome(
                "Heart", track("spotify:episode:1", false), () -> expected, () -> session).reason);
        assertEquals("track_changed", SpotifyCollectionAction.outcome(
                "Heart", expected, () -> track("spotify:track:other", false), () -> session).reason);
        assertEquals("no_session", SpotifyCollectionAction.outcome(
                "Heart", expected, () -> expected, () -> null).reason);

        FakeSession otherApp = new FakeSession();
        otherApp.packageName = "com.other.app";
        otherApp.trackUri = "spotify:track:abc";
        otherApp.actions = session.actions;
        assertEquals("not_spotify", SpotifyCollectionAction.outcome(
                "Heart", expected, () -> expected, () -> otherApp).reason);

        FakeSession mismatch = new FakeSession();
        mismatch.trackUri = "spotify:track:other";
        mismatch.actions = session.actions;
        assertEquals("session_track_mismatch", SpotifyCollectionAction.outcome(
                "Heart", expected, () -> expected, () -> mismatch).reason);

        FakeSession noAction = new FakeSession();
        noAction.trackUri = "spotify:track:abc";
        noAction.actions = Collections.singletonList(action("SAVE_OFFLINE", "Save offline"));
        assertEquals("no_collection_action", SpotifyCollectionAction.outcome(
                "Heart", expected, () -> expected, () -> noAction).reason);
    }

    @Test
    public void matchesRenamedLikedActionVocabularyWithoutMatchingOfflineSave() {
        assertTrue(SpotifyCollectionAction.isCollectionAction("com.spotify.ACTION_LIKE"));
        assertTrue(SpotifyCollectionAction.isCollectionAction("Remove from Liked Songs"));
        assertTrue(SpotifyCollectionAction.isCollectionAction("Add to your library"));
        assertTrue(SpotifyCollectionAction.isCollectionAction("Save track"));
        assertTrue(SpotifyCollectionAction.isCollectionAction("喜欢"));
        assertFalse(SpotifyCollectionAction.isCollectionAction("SAVE_OFFLINE"));
        assertFalse(SpotifyCollectionAction.isCollectionAction("add_to_queue"));
        assertFalse(SpotifyCollectionAction.isCollectionAction("dislike"));
    }

    @Test
    public void acceptsAbsentOrFlexibleSessionTrackUriAndRejectsTypeMismatch() {
        SpotifyTrack expected = track("spotify:track:abc", false);

        FakeSession absentUri = new FakeSession();
        absentUri.trackUri = "";
        absentUri.actions = Collections.singletonList(action("com.spotify.HEART", "Like"));
        assertTrue(SpotifyCollectionAction.dispatch("Heart", expected, () -> expected, () -> absentUri));
        assertEquals("com.spotify.HEART", absentUri.dispatched.get());

        assertTrue(SpotifyCollectionAction.sameTrackUri("spotify:track:abc", "abc"));
        assertTrue(SpotifyCollectionAction.sameTrackUri("spotify:track:abc", "spotify:track:abc?si=1"));
        assertFalse(SpotifyCollectionAction.sameTrackUri("spotify:track:abc", "spotify:episode:abc"));
    }
}
