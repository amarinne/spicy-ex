package com.eza.spicyex.lyrics.render;

/**
 * Immutable primitive-backed theme ink palette for projected (Android Auto) lyric surfaces.
 *
 * <p>Phone surfaces leave {@link LyricsRenderConfig#ink} {@code null} and retain their existing
 * render behavior unchanged. Android Auto surfaces pass a dark or light {@code LyricsInk} derived
 * either from Gearhead's active Compose color scheme or from {@code Configuration.uiMode}.
 */
public final class LyricsInk {
    public static final int DARK_PRIMARY = 0xFFFFFFFF;
    public static final int DARK_SECONDARY = 0xFFFFFFFF; // Dark-mode reading and translation stay fully bright
    public static final int DARK_BACKGROUND_VOCAL = 0xFFAAAAAA; // rgb(170,170,170)
    public static final float DARK_UNSUNG_ALPHA = 0.35f;

    public static final int LIGHT_PRIMARY = 0xFF1C1B1F; // M3 light onSurface
    public static final int LIGHT_SECONDARY = 0xB31C1B1F; // 70% dark ink (~M3 onSurfaceVariant)
    public static final int LIGHT_BACKGROUND_VOCAL = 0x991C1B1F; // 60% dark ink
    public static final float LIGHT_UNSUNG_ALPHA = 0.50f;

    public static final LyricsInk DARK = new LyricsInk(
            false, DARK_PRIMARY, DARK_SECONDARY, DARK_BACKGROUND_VOCAL, DARK_UNSUNG_ALPHA, true);
    public static final LyricsInk LIGHT = new LyricsInk(
            true, LIGHT_PRIMARY, LIGHT_SECONDARY, LIGHT_BACKGROUND_VOCAL, LIGHT_UNSUNG_ALPHA, false);

    public final boolean light;
    public final int primaryColor;
    public final int secondaryColor;
    public final int backgroundVocalColor;
    public final float unsungAlpha;
    public final boolean lineShadowEnabled;

    public LyricsInk(boolean light, int primaryColor, int secondaryColor,
                     int backgroundVocalColor, float unsungAlpha, boolean lineShadowEnabled) {
        this.light = light;
        this.primaryColor = primaryColor;
        this.secondaryColor = secondaryColor;
        this.backgroundVocalColor = backgroundVocalColor;
        this.unsungAlpha = Math.max(0.1f, Math.min(1f, unsungAlpha));
        this.lineShadowEnabled = lineShadowEnabled;
    }

    public static LyricsInk forNightMode(boolean nightMode) {
        return nightMode ? DARK : LIGHT;
    }

    /**
     * Build a verified theme ink snapshot from Gearhead's active Compose color scheme colors.
     * Falls back to {@link #DARK} or {@link #LIGHT} whenever a candidate token is transparent,
     * wrong polarity, or fails minimum contrast against {@code surfaceArgb}.
     */
    public static LyricsInk fromScheme(boolean isDark, int surfaceArgb, int onSurfaceArgb,
                                       int textPrimaryArgb, int textSecondaryArgb) {
        boolean light = !isDark;
        int fallbackPrimary = light ? LIGHT_PRIMARY : DARK_PRIMARY;
        int fallbackSecondary = light ? LIGHT_SECONDARY : DARK_SECONDARY;
        boolean hasSurface = alpha(surfaceArgb) >= 0xC0;

        int primary = pickPrimary(light, surfaceArgb, hasSurface, textPrimaryArgb, onSurfaceArgb, fallbackPrimary);
        int secondary = pickSecondary(light, surfaceArgb, hasSurface, primary, textSecondaryArgb, fallbackSecondary);
        int bgVocal = light ? withAlpha(primary, 0x99)
                : (primary == DARK_PRIMARY ? DARK_BACKGROUND_VOCAL : withAlpha(primary, 0xAA));
        float unsung = light ? LIGHT_UNSUNG_ALPHA : DARK_UNSUNG_ALPHA;
        boolean shadow = !light;
        return new LyricsInk(light, primary, secondary, bgVocal, unsung, shadow);
    }

    private static int pickPrimary(boolean light, int surfaceArgb, boolean hasSurface,
                                   int textPrimaryArgb, int onSurfaceArgb, int fallback) {
        if (validInk(textPrimaryArgb, light, surfaceArgb, hasSurface, 4.5)) {
            return opaque(textPrimaryArgb);
        }
        if (validInk(onSurfaceArgb, light, surfaceArgb, hasSurface, 4.5)) {
            return opaque(onSurfaceArgb);
        }
        return fallback;
    }

    private static int pickSecondary(boolean light, int surfaceArgb, boolean hasSurface,
                                     int primaryArgb, int textSecondaryArgb, int fallback) {
        int defaultAlpha = light ? 0xB3 : 0xFF;
        if (validInk(textSecondaryArgb, light, surfaceArgb, hasSurface, 3.0)) {
            if (rgb(textSecondaryArgb) == rgb(primaryArgb) && alpha(textSecondaryArgb) >= 0xE6) {
                return withAlpha(textSecondaryArgb, defaultAlpha);
            }
            return textSecondaryArgb;
        }
        return rgb(primaryArgb) == rgb(fallback) ? fallback : withAlpha(primaryArgb, defaultAlpha);
    }

    private static boolean validInk(int candidateArgb, boolean lightSurface,
                                    int surfaceArgb, boolean hasSurface, double minContrast) {
        if (alpha(candidateArgb) < 0x99) return false;
        double lum = relativeLuminance(candidateArgb);
        if (lightSurface ? lum >= 0.40 : lum <= 0.40) return false;
        if (!hasSurface) return true;
        int effectiveFg = alpha(candidateArgb) == 0xFF
                ? candidateArgb : compositeOver(candidateArgb, surfaceArgb);
        return contrastRatio(effectiveFg, surfaceArgb) >= minContrast;
    }

    public static double contrastRatio(int fgArgb, int bgArgb) {
        int fg = alpha(fgArgb) == 0xFF ? fgArgb : compositeOver(fgArgb, bgArgb);
        double l1 = relativeLuminance(fg);
        double l2 = relativeLuminance(bgArgb);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    public static double relativeLuminance(int argb) {
        double r = linearize(((argb >>> 16) & 0xFF) / 255.0);
        double g = linearize(((argb >>> 8) & 0xFF) / 255.0);
        double b = linearize((argb & 0xFF) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linearize(double channel) {
        return channel <= 0.03928 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    public static int compositeOver(int fgArgb, int bgArgb) {
        float a = alpha(fgArgb) / 255f;
        float inv = 1f - a;
        int r = Math.round(((fgArgb >>> 16) & 0xFF) * a + ((bgArgb >>> 16) & 0xFF) * inv);
        int g = Math.round(((fgArgb >>> 8) & 0xFF) * a + ((bgArgb >>> 8) & 0xFF) * inv);
        int b = Math.round((fgArgb & 0xFF) * a + (bgArgb & 0xFF) * inv);
        return 0xFF000000 | (clampByte(r) << 16) | (clampByte(g) << 8) | clampByte(b);
    }

    public static int withAlpha(int argb, int alpha) {
        return (clampByte(alpha) << 24) | (argb & 0x00FFFFFF);
    }

    private static int opaque(int argb) { return 0xFF000000 | (argb & 0x00FFFFFF); }
    private static int alpha(int argb) { return (argb >>> 24) & 0xFF; }
    private static int rgb(int argb) { return argb & 0x00FFFFFF; }
    private static int clampByte(int value) { return Math.max(0, Math.min(255, value)); }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LyricsInk)) return false;
        LyricsInk o = (LyricsInk) other;
        return light == o.light
                && primaryColor == o.primaryColor
                && secondaryColor == o.secondaryColor
                && backgroundVocalColor == o.backgroundVocalColor
                && Float.compare(unsungAlpha, o.unsungAlpha) == 0
                && lineShadowEnabled == o.lineShadowEnabled;
    }

    @Override public int hashCode() {
        int result = light ? 1 : 0;
        result = 31 * result + primaryColor;
        result = 31 * result + secondaryColor;
        result = 31 * result + backgroundVocalColor;
        result = 31 * result + Float.floatToIntBits(unsungAlpha);
        result = 31 * result + (lineShadowEnabled ? 1 : 0);
        return result;
    }

    @Override public String toString() {
        return "LyricsInk{light=" + light
                + ", primary=#" + Integer.toHexString(primaryColor)
                + ", secondary=#" + Integer.toHexString(secondaryColor)
                + ", unsungAlpha=" + unsungAlpha
                + ", shadow=" + lineShadowEnabled + "}";
    }
}
