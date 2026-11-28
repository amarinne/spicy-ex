package com.eza.spicyex;

public final class CurrentLyricState {
    public final String trackUri;
    public final String title;
    public final String artist;
    public final String album;
    public final String backend;
    public final String language;
    public final String originalLine;
    public final String romanizedLine;
    public final String translatedLine;
    public final long positionMs;
    public final long durationMs;
    public final int lineIndex;
    public final boolean playing;
    public final long updatedAtMs;
    public final String status;
    public final String error;

    private static volatile CurrentLyricState current = empty();

    private CurrentLyricState(
            String trackUri,
            String title,
            String artist,
            String album,
            String backend,
            String language,
            String originalLine,
            String romanizedLine,
            String translatedLine,
            long positionMs,
            long durationMs,
            int lineIndex,
            boolean playing,
            long updatedAtMs,
            String status,
            String error
    ) {
        this.trackUri = trackUri;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.backend = backend;
        this.language = language;
        this.originalLine = originalLine;
        this.romanizedLine = romanizedLine;
        this.translatedLine = translatedLine;
        this.positionMs = positionMs;
        this.durationMs = durationMs;
        this.lineIndex = lineIndex;
        this.playing = playing;
        this.updatedAtMs = updatedAtMs;
        this.status = status;
        this.error = error;
    }

    public static CurrentLyricState get() {
        return current;
    }

    public static void updateLine(
            SpotifyTrack track,
            String backend,
            String language,
            String originalLine,
            String romanizedLine,
            String translatedLine,
            long positionMs,
            int lineIndex,
            boolean playing,
            String status
    ) {
        if (track == null) return;
        current = new CurrentLyricState(
                track.uri,
                track.title,
                track.artist,
                track.album,
                backend,
                language,
                safe(originalLine),
                safe(romanizedLine),
                safe(translatedLine),
                positionMs,
                track.duration,
                lineIndex,
                playing,
                System.currentTimeMillis(),
                safe(status),
                ""
        );
    }


    private static CurrentLyricState empty() {
        return new CurrentLyricState("", "", "", "", "", "", "", "", "", 0, 0, -1, false, 0, "idle", "");
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

}
