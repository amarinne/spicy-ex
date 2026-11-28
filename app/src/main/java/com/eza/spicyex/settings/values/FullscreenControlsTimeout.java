package com.eza.spicyex.settings.values;

/** Canonical codec for {@code Settings.FULLSCREEN_CONTROLS} auto-hide delay. */
public final class FullscreenControlsTimeout {
    private FullscreenControlsTimeout() {
    }

    /** Accepts all canonical values plus the retired preset wording ("Always on"). */
    public static int parseSeconds(String value) {
        if (value == null || "Always".equalsIgnoreCase(value)
                || "Always on".equalsIgnoreCase(value)) return 0;
        String digits = value.trim().replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 0;
        try {
            return Math.max(1, Math.min(30, Integer.parseInt(digits)));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static String formatValue(int seconds) {
        if (seconds <= 0 || seconds > 30) return "Always";
        return seconds == 1 ? "1 second" : seconds + " seconds";
    }
}
