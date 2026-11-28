package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.LyricsDocument;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import java.net.URI;

/** Response credit with the contributor links supplied by the provider. */
public final class SpicyOrgAttributionView extends TextView {
    private LyricsDocument boundDocument;
    private boolean boundIncludeProvider = true;
    private boolean boundIncludeWriters;

    public SpicyOrgAttributionView(Context context) {
        super(context);
        setTextSize(12);
        setTextColor(Color.rgb(210, 210, 210));
        setLinkTextColor(Color.WHITE);
        setGravity(Gravity.CENTER);
        int padding = Math.round(6 * getResources().getDisplayMetrics().density);
        setPadding(padding, padding, padding, padding);
        setMovementMethod(LinkMovementMethod.getInstance());
        setVisibility(View.GONE);
    }

    public void bind(LyricsDocument document) {
        bind(document, true);
    }

    public void bind(LyricsDocument document, boolean includeProvider) {
        bind(document, includeProvider, false);
    }

    public void bindOutro(LyricsDocument document) {
        bind(document, true, true);
    }

    private void bind(LyricsDocument document, boolean includeProvider, boolean includeWriters) {
        if (boundDocument == document && boundIncludeProvider == includeProvider
                && boundIncludeWriters == includeWriters) return;
        SpannableStringBuilder text = new SpannableStringBuilder();
        if (includeWriters && document != null && document.songWriters != null
                && !document.songWriters.trim().isEmpty()) {
            text.append("Written by: ").append(document.songWriters.trim());
        }
        boolean previousContributor = false;
        for (SpicyOrgAttribution.Credit credit : SpicyOrgAttribution.credits(document, includeProvider)) {
            if (text.length() > 0) text.append(previousContributor ? ", " : "\n");
            int start = text.length() + Math.max(0, credit.nameStart);
            text.append(credit.label);
            previousContributor = credit.nameStart >= 0;
            if (credit.nameStart >= 0 && webLink(credit.url)) text.setSpan(new URLSpan(credit.url), start, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        boundDocument = document;
        boundIncludeProvider = includeProvider;
        boundIncludeWriters = includeWriters;
        setText(text);
        setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private static boolean webLink(String url) {
        try {
            URI uri = URI.create(url);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException ignored) { return false; }
    }
}
