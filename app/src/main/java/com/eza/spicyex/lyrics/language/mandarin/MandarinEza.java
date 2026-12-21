package com.eza.spicyex.lyrics.language.mandarin;

import java.text.Normalizer;
import java.util.List;

/**
 * Renders one reading line as the Mandarin eza式 display string, layers 2-4 of revision
 * {@code eza-2026-11-15.3}: sandhi, the line-wide tone-4 pass, then spelling and marks.
 */
public final class MandarinEza {
    /** Shared revision and adapter identity of the Mandarin eza式 layers. */
    public static final String REVISION = MandarinSandhi.REVISION;
    public static final String ADAPTER_REVISION = REVISION + "/adapter-2026-11-15.1";
    public static final String PROVIDER_VERSION = "0.7.0";

    private MandarinEza() {
    }

    /** Layers 2-4 over the line. Call this from a whole-line renderer: layer 3 needs adjacency. */
    public static String render(MandarinReadingLine line, boolean tones) {
        return MandarinSandhi.renderEza(line, tones);
    }

    /** Layer 4 only, over an already realized surface. */
    public static String render(MandarinReadingLine line, List<List<String>> surface, boolean tones) {
        int tokenCount = line.tokens().size();
        StringBuilder out = new StringBuilder(Math.max(16, line.text().length() * 4));
        boolean previous = false;
        boolean needNfcCheck = false;
        for (int index = 0; index < tokenCount; index++) {
            MandarinToken token = line.tokens().get(index);
            if (!"han".equals(token.kind())) {
                String txt = token.text();
                out.append(txt);
                if (!needNfcCheck && hasNonAscii(txt)) needNfcCheck = true;
                previous = false;
                continue;
            }
            if (previous) out.append(' ');
            previous = true;
            List<String> spoken = surface == null ? null : surface.get(index);
            List<MandarinSyllable> syls = token.syllables();
            for (int at = 0, sn = syls.size(); at < sn; at++) {
                if (at > 0) out.append(' ');
                MandarinSyllable syllable = syls.get(at);
                if (syllable.isUnavailable()) {
                    out.append('?');
                    continue;
                }
                if (spoken != null && at < spoken.size()) {
                    out.append(MandarinSpelling.spell(spoken.get(at), tones));
                } else {
                    out.append(MandarinSpelling.spell(syllable.letters(), syllable.digit(), tones));
                }
            }
        }
        String result = out.toString();
        if (!needNfcCheck) return result;
        return Normalizer.isNormalized(result, Normalizer.Form.NFC)
                ? result : Normalizer.normalize(result, Normalizer.Form.NFC);
    }

    static boolean hasNonAscii(String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            if (s.charAt(i) >= 0x80) return true;
        }
        return false;
    }
}
