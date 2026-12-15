package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.SpicyOrgPolicy;


import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Credits follow the source of each response, rather than the API used to fetch it. */
public final class SpicyOrgAttribution {
    public static final class Credit {
        public final String label;
        public final String url;
        public final int nameStart;

        private Credit(String label, String url) {
            this(label, url, -1);
        }

        private Credit(String label, String url, int nameStart) {
            this.label = label;
            this.url = url;
            this.nameStart = nameStart;
        }
    }

    private SpicyOrgAttribution() { }

    public static List<Credit> credits(LyricsDocument document) {
        return credits(document, true);
    }

    /** Display provenance without changing the canonical provider or catalog identity. */
    public static String sourceLabel(LyricsDocument document) {
        if (document == null) return "Unknown source";
        return providerLabel(document);
    }

    private static String providerLabel(LyricsDocument document) {
        if (SpicyOrgPolicy.isRestricted(document)) {
            switch (LyricUtils.safe(document.spicyOrgSource).trim()) {
                case "spicy_lyrics": return "Spicy Lyrics";
                case "apple_music": return "Apple Music";
                case "spotify": return "Spotify";
                case "musixmatch": return "Musixmatch";
                default: return "Unknown source";
            }
        }
        String provider = LyricUtils.safe(document.provider).trim();
        if (provider.toLowerCase(java.util.Locale.ROOT).endsWith(" cache")) {
            provider = provider.substring(0, provider.length() - " cache".length()).trim();
        }
        return provider.isEmpty() ? "unknown" : provider;
    }

    /** The source footer already displays the provider, so it only needs contributor links. */
    public static List<Credit> credits(LyricsDocument document, boolean includeProvider) {
        if (document == null) return Collections.emptyList();
        List<Credit> credits = new ArrayList<>();
        if (includeProvider && SpicyOrgPolicy.isRestricted(document)) {
            credits.add(new Credit((SpicyOrgPolicy.isRestricted(document) ? "Lyrics from " : "")
                    + sourceLabel(document), ""));
        }
        if (SpicyOrgPolicy.isRestricted(document)) {
            String source = LyricUtils.safe(document.spicyOrgSource).trim();
            if ("spicy_lyrics".equals(source)) {
                addContributor(credits, "uploaded by ", document.spicyOrgUploader, document.spicyOrgUploaderUrl);
                addContributor(credits, "made by ", document.spicyOrgMaker, document.spicyOrgMakerUrl);
            }
        }
        return Collections.unmodifiableList(credits);
    }

    private static void addContributor(List<Credit> credits, String prefix, String name, String url) {
        String trimmedName = LyricUtils.safe(name).trim();
        if (!trimmedName.isEmpty()) {
            credits.add(new Credit(prefix + trimmedName, LyricUtils.safe(url).trim(), prefix.length()));
        }
    }
}
