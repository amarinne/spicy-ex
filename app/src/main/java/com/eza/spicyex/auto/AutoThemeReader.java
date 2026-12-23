package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.render.LyricsInk;
import java.lang.reflect.Method;

/**
 * Reads Gearhead's active Compose color scheme ({@code CoolwalkColorScheme} or
 * {@code TemplateColorScheme}) synchronously inside an owned lyric composition and converts it
 * into an immutable primitive-backed {@link LyricsInk}.
 *
 * <p>Never retains a {@code Composer} or color-scheme instance beyond the active call.
 */
final class AutoThemeReader {
    private static volatile int coolwalkGettersVerified; // 0 = unknown, 1 = verified, -1 = parse toString
    private static volatile int templateGettersVerified;

    private AutoThemeReader() {}

    static String diagnosticsSummary() {
        return "coolwalk=" + stateName(coolwalkGettersVerified)
                + ",template=" + stateName(templateGettersVerified);
    }

    static void resetVerificationForTest() {
        coolwalkGettersVerified = 0;
        templateGettersVerified = 0;
    }

    private static String stateName(int state) {
        if (state > 0) return "verified";
        if (state < 0) return "fallback";
        return "unverified";
    }

    static LyricsInk readInk(Object composer, boolean preferTemplate, AndroidAutoResolver.Results symbols) {
        if (composer == null || symbols == null) return null;
        LyricsInk primary = preferTemplate
                ? readTemplate(composer, symbols) : readCoolwalk(composer, symbols);
        if (primary != null) return primary;
        return preferTemplate
                ? readCoolwalk(composer, symbols) : readTemplate(composer, symbols);
    }

    private static LyricsInk readCoolwalk(Object composer, AndroidAutoResolver.Results symbols) {
        if (symbols.coolwalkSchemeReader == null || symbols.coolwalkIsDark == null) return null;
        try {
            Object scheme = symbols.coolwalkSchemeReader.invoke(null, composer);
            if (scheme == null) return null;
            boolean isDark = (Boolean) symbols.coolwalkIsDark.invoke(scheme);
            return extractInk(scheme, isDark,
                    symbols.coolwalkSurface, symbols.coolwalkOnSurface,
                    symbols.coolwalkTextPrimary, symbols.coolwalkTextSecondary,
                    symbols.colorToArgb, true);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static LyricsInk readTemplate(Object composer, AndroidAutoResolver.Results symbols) {
        if (symbols.templateSchemeReader == null || symbols.templateIsDark == null) return null;
        try {
            Object scheme = symbols.templateSchemeReader.invoke(null, composer);
            if (scheme == null) return null;
            boolean isDark = (Boolean) symbols.templateIsDark.invoke(scheme);
            return extractInk(scheme, isDark,
                    symbols.templateSurface, symbols.templateOnSurface,
                    symbols.templateTextPrimary, symbols.templateTextSecondary,
                    symbols.colorToArgb, false);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static LyricsInk extractInk(Object scheme, boolean isDark,
                                        Method surfaceMethod, Method onSurfaceMethod,
                                        Method textPrimaryMethod, Method textSecondaryMethod,
                                        Method colorToArgb, boolean coolwalk) throws Exception {
        boolean haveGetters = surfaceMethod != null && onSurfaceMethod != null
                && textPrimaryMethod != null && textSecondaryMethod != null && colorToArgb != null;
        int state = coolwalk ? coolwalkGettersVerified : templateGettersVerified;
        if (haveGetters && state >= 0) {
            long surfaceRaw = (Long) surfaceMethod.invoke(scheme);
            long onSurfaceRaw = (Long) onSurfaceMethod.invoke(scheme);
            long textPrimaryRaw = (Long) textPrimaryMethod.invoke(scheme);
            long textSecondaryRaw = (Long) textSecondaryMethod.invoke(scheme);
            // Sentinel scheme (e.g. mls.a with all 16L = Color.Unspecified) must fail closed.
            if (surfaceRaw == 16L && onSurfaceRaw == 16L && textPrimaryRaw == 16L) {
                return null;
            }
            int surface = toArgb(colorToArgb, surfaceRaw);
            int onSurface = toArgb(colorToArgb, onSurfaceRaw);
            int textPrimary = toArgb(colorToArgb, textPrimaryRaw);
            int textSecondary = toArgb(colorToArgb, textSecondaryRaw);
            if (state == 0) {
                int[] parsed = parseSchemeColors(scheme.toString());
                if (parsed != null && colorsClose(surface, parsed[0]) && colorsClose(onSurface, parsed[1])
                        && colorsClose(textPrimary, parsed[2]) && colorsClose(textSecondary, parsed[3])) {
                    if (coolwalk) coolwalkGettersVerified = 1; else templateGettersVerified = 1;
                } else if (parsed != null) {
                    if (coolwalk) coolwalkGettersVerified = -1; else templateGettersVerified = -1;
                    return buildFromParsed(isDark, parsed);
                }
            }
            return LyricsInk.fromScheme(isDark, surface, onSurface, textPrimary, textSecondary);
        }
        int[] parsed = parseSchemeColors(scheme.toString());
        if (parsed != null) return buildFromParsed(isDark, parsed);
        return LyricsInk.forNightMode(isDark);
    }

    private static int toArgb(Method colorToArgb, long packedColor) throws Exception {
        if (packedColor == 16L) return 0;
        return (Integer) colorToArgb.invoke(null, packedColor);
    }

    private static LyricsInk buildFromParsed(boolean isDark, int[] parsed) {
        if (parsed[0] == 0 && parsed[1] == 0 && parsed[2] == 0) return null;
        return LyricsInk.fromScheme(isDark, parsed[0], parsed[1], parsed[2], parsed[3]);
    }

    private static boolean colorsClose(int a, int b) {
        return Math.abs(((a >>> 24) & 0xFF) - ((b >>> 24) & 0xFF)) <= 2
                && Math.abs(((a >>> 16) & 0xFF) - ((b >>> 16) & 0xFF)) <= 2
                && Math.abs(((a >>> 8) & 0xFF) - ((b >>> 8) & 0xFF)) <= 2
                && Math.abs((a & 0xFF) - (b & 0xFF)) <= 2;
    }

    static LyricsInk parseColorSchemeString(String dump, boolean isDark) {
        int[] parsed = parseSchemeColors(dump);
        if (parsed == null) return null;
        return buildFromParsed(isDark, parsed);
    }

    /** Parse {@code surface}, {@code onSurface}, {@code textPrimary}, {@code textSecondary} from Kotlin {@code toString()}. */
    static int[] parseSchemeColors(String dump) {
        if (dump == null || dump.isEmpty()) return null;
        int surface = parseLabeledColor(dump, ", surface=Color(");
        int onSurface = parseLabeledColor(dump, ", onSurface=Color(");
        int textPrimary = parseLabeledColor(dump, ", textPrimary=Color(");
        int textSecondary = parseLabeledColor(dump, ", textSecondary=Color(");
        if (surface == Integer.MIN_VALUE && onSurface == Integer.MIN_VALUE && textPrimary == Integer.MIN_VALUE) {
            return null;
        }
        return new int[]{
                surface == Integer.MIN_VALUE ? 0 : surface,
                onSurface == Integer.MIN_VALUE ? 0 : onSurface,
                textPrimary == Integer.MIN_VALUE ? 0 : textPrimary,
                textSecondary == Integer.MIN_VALUE ? 0 : textSecondary
        };
    }

    private static int parseLabeledColor(String dump, String label) {
        int start = dump.indexOf(label);
        if (start < 0) return Integer.MIN_VALUE;
        int p = start + label.length();
        int end = dump.indexOf(')', p);
        if (end < 0) return Integer.MIN_VALUE;
        String body = dump.substring(p, end);
        int c1 = body.indexOf(',');
        if (c1 < 0) return Integer.MIN_VALUE;
        int c2 = body.indexOf(',', c1 + 1);
        if (c2 < 0) return Integer.MIN_VALUE;
        int c3 = body.indexOf(',', c2 + 1);
        if (c3 < 0) return Integer.MIN_VALUE;
        int c4 = body.indexOf(',', c3 + 1);
        String aStr = c4 < 0 ? body.substring(c3 + 1) : body.substring(c3 + 1, c4);
        try {
            float r = Float.parseFloat(body.substring(0, c1).trim());
            float g = Float.parseFloat(body.substring(c1 + 1, c2).trim());
            float b = Float.parseFloat(body.substring(c2 + 1, c3).trim());
            float a = Float.parseFloat(aStr.trim());
            return (toByte(a) << 24) | (toByte(r) << 16) | (toByte(g) << 8) | toByte(b);
        } catch (NumberFormatException ignored) {
            return Integer.MIN_VALUE;
        }
    }

    private static int toByte(float component) {
        if (Float.isNaN(component)) return 0;
        return Math.max(0, Math.min(255, Math.round(component * 255f)));
    }
}
