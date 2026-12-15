package com.eza.spicyex.hooks;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.settings.values.LikedSongsButton;
import com.eza.spicyex.settings.values.StoredValues;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Resolves and dispatches Spotify's Add-to-Liked-Songs {@code PlaybackState.CustomAction}.
 *
 * <p>Spotify's custom action ID is not a public contract and has shifted across builds, so matching
 * uses a word-boundary vocabulary rather than a single literal substring. Every refusal carries a
 * reason token so logs identify which guard rejected the tap.
 */
final class SpotifyCollectionAction {
    static final class AdvertisedAction {
        final String id;
        final String label;

        AdvertisedAction(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    interface Session {
        String packageName();
        /** The session's track URI, or empty when the session does not publish one. */
        String trackUri();
        List<AdvertisedAction> advertisedActions();
        boolean dispatch(String actionId);
    }

    /** Dispatch result and the first guard that refused when {@code dispatched} is false. */
    static final class Outcome {
        final boolean dispatched;
        final String reason;

        Outcome(boolean dispatched, String reason) {
            this.dispatched = dispatched;
            this.reason = reason;
        }
    }

    private SpotifyCollectionAction() {}

    static boolean enabled(String mode) {
        return StoredValues.fromStored(LikedSongsButton.class, mode) != LikedSongsButton.DEFAULT;
    }

    static boolean dispatch(String mode, SpotifyTrack expected, Supplier<SpotifyTrack> currentTrack,
                            Supplier<Session> sessionSupplier) {
        return outcome(mode, expected, currentTrack, sessionSupplier).dispatched;
    }

    static Outcome outcome(String mode, SpotifyTrack expected, Supplier<SpotifyTrack> currentTrack,
                           Supplier<Session> sessionSupplier) {
        if (!enabled(mode)) return new Outcome(false, "mode_off");
        if (!isSong(expected)) return new Outcome(false, "not_a_song");
        try {
            SpotifyTrack current = currentTrack.get();
            if (!matches(expected, current)) return new Outcome(false, "track_changed");
            Session session = sessionSupplier.get();
            if (session == null) return new Outcome(false, "no_session");
            if (!"com.spotify.music".equals(session.packageName())) {
                return new Outcome(false, "not_spotify");
            }
            String sessionUri = LyricUtils.safe(session.trackUri()).trim();
            // An omitted media ID is not a mismatch; a reported different URI still refuses.
            if (!sessionUri.isEmpty() && !sameTrackUri(expected.uri, sessionUri)) {
                return new Outcome(false, "session_track_mismatch");
            }
            String actionId = collectionActionId(session.advertisedActions());
            if (actionId == null) return new Outcome(false, "no_collection_action");
            if (!matches(expected, currentTrack.get())) return new Outcome(false, "track_changed");
            String latestSessionUri = LyricUtils.safe(session.trackUri()).trim();
            if (!latestSessionUri.isEmpty() && !sameTrackUri(expected.uri, latestSessionUri)) {
                return new Outcome(false, "session_track_mismatch");
            }
            boolean sent = session.dispatch(actionId);
            return new Outcome(sent, sent ? "dispatched" : "dispatch_refused");
        } catch (RuntimeException unavailable) {
            return new Outcome(false, "error_" + unavailable.getClass().getSimpleName());
        }
    }

    static String collectionActionId(List<AdvertisedAction> actions) {
        if (actions == null) return null;
        for (AdvertisedAction action : actions) {
            if (action == null || action.id == null) continue;
            if (isCollectionAction(action.id) || isCollectionAction(action.label)) {
                return action.id;
            }
        }
        return null;
    }

    static final String[] ACTION_TOKENS = {
            "collection", "like", "liked", "favorite", "favourite", "heart", "喜欢", "收藏", "点赞"
    };

    private static final String[] QUALIFIED_TOKENS = {"save", "saved", "add"};
    private static final String[] QUALIFIERS = {"library", "song", "track", "music", "collection"};

    static boolean isCollectionAction(String value) {
        String text = value == null ? "" : value.toLowerCase(Locale.ROOT);
        if (text.isEmpty()) return false;
        for (String token : ACTION_TOKENS) {
            if (hasToken(text, token)) return true;
        }
        for (String token : QUALIFIED_TOKENS) {
            if (!hasToken(text, token)) continue;
            for (String qualifier : QUALIFIERS) {
                if (hasToken(text, qualifier)) return true;
            }
        }
        return false;
    }

    private static boolean hasToken(String text, String token) {
        int at = text.indexOf(token);
        while (at >= 0) {
            boolean start = at == 0 || !isWordChar(text.charAt(at - 1));
            int end = at + token.length();
            boolean stop = end >= text.length() || !isWordChar(text.charAt(end));
            if (start && stop) return true;
            at = text.indexOf(token, at + 1);
        }
        return false;
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }

    static boolean sameTrackUri(String expectedUri, String sessionUri) {
        String expectedId = trackIdOf(expectedUri);
        String sessionId = trackIdOf(sessionUri);
        if (expectedId.isEmpty() || !expectedId.equals(sessionId)) return false;
        String expectedType = itemTypeOf(expectedUri);
        String sessionType = itemTypeOf(sessionUri);
        return sessionType.isEmpty() || expectedType.isEmpty() || sessionType.equals(expectedType);
    }

    private static String trackIdOf(String value) {
        String text = LyricUtils.safe(value).trim();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '?' || c == '#') {
                text = text.substring(0, i);
                break;
            }
        }
        int colon = text.lastIndexOf(':');
        return (colon >= 0 ? text.substring(colon + 1) : text).trim();
    }

    private static String itemTypeOf(String value) {
        String text = LyricUtils.safe(value).trim();
        int first = text.indexOf(':');
        if (first < 0) return "";
        int second = text.indexOf(':', first + 1);
        return second < 0 ? "" : text.substring(first + 1, second).trim();
    }

    static String describeActions(List<AdvertisedAction> actions) {
        if (actions == null || actions.isEmpty()) return "none";
        StringBuilder out = new StringBuilder();
        for (AdvertisedAction action : actions) {
            if (action == null) continue;
            if (out.length() > 0) out.append(',');
            out.append('"').append(bound(action.id)).append('"');
            if (action.label != null && !action.label.isEmpty()) {
                out.append(" name=\"").append(bound(action.label)).append('"');
            }
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    static String wantedTokens() {
        StringBuilder out = new StringBuilder();
        for (String token : ACTION_TOKENS) {
            if (out.length() > 0) out.append('|');
            out.append(token);
        }
        return out.toString();
    }

    private static String bound(String value) {
        String text = value == null ? "" : value.replace('\n', ' ').trim();
        return text.length() <= 64 ? text : text.substring(0, 64);
    }

    static boolean isSong(SpotifyTrack track) {
        return track != null && track.uri != null && track.uri.startsWith("spotify:track:")
                && track.uri.length() > "spotify:track:".length();
    }

    private static boolean matches(SpotifyTrack expected, SpotifyTrack current) {
        return current != null && expected.uri.equals(current.uri) && expected.saved == current.saved;
    }
}
