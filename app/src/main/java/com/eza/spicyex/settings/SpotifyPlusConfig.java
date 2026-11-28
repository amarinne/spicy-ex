package com.eza.spicyex.settings;

import com.eza.spicyex.Settings;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Owns hook/runtime reads from the host-process "SpotifyPlus" preferences.
 * Does not own panel writes (SettingsStore), schema/defaults (Settings), or UI normalization.
 * Acts as the bridge between Spotify-process prefs and module runtime settings.
 */
public final class SpotifyPlusConfig implements SettingsReader {
    public static final String PREFS_NAME = "SpotifyPlus";

    // Value constants shared by Settings declarations and normalization helpers.
    public static final String CHINESE_MODE_PINYIN = "pinyin";
    public static final String CHINESE_MODE_JYUTPING = "jyutping";
    public static final String JP_READING_FURIGANA_ONLY = "furigana_only";
    public static final String JP_READING_FURIGANA_ROMAJI = "furigana_romaji";
    public static final String JP_READING_ROMAJI_ONLY = "romaji_only";

    private final SharedPreferences hostPrefs;
    private final Context appContext;

    private SpotifyPlusConfig(SharedPreferences hostPrefs, Context appContext) {
        this.hostPrefs = hostPrefs;
        this.appContext = appContext;
        SettingsStore.migrateAll(hostPrefs);
    }

    public static SpotifyPlusConfig from(Context context) {
        Context ctx = context.getApplicationContext();
        if (ctx == null) ctx = context;
        return new SpotifyPlusConfig(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), ctx);
    }

    // Single source of truth: the "SpotifyPlus" prefs in THIS process. In the hook that's Spotify's
    // own prefs, written by the in-Spotify settings panel (same process) — so reads are live and need
    // no IPC. In the (now-removed) standalone app it was that app's prefs.

    public <T> T get(Settings.Setting<T> setting) {
        return SettingsStore.readSetting(hostPrefs, appContext, setting);
    }

    /** An orientation-specific setting has its own landscape value (it was changed while in
     *  landscape), rather than reading through to the portrait one. False in portrait. */
    public boolean hasOwnLandscapeValue(Settings.Setting<?> setting) {
        String landscapeKey = Settings.landscapeKey(appContext, setting);
        return landscapeKey != null && hostPrefs.contains(landscapeKey);
    }

    /** True in landscape when an orientation-specific setting has not been overridden for
     *  landscape yet and therefore inherits the portrait value. False in portrait. */
    public boolean inheritsPortraitValue(Settings.Setting<?> setting) {
        return inheritsPortraitValue(appContext, setting);
    }

    /** Same as {@link #inheritsPortraitValue(Settings.Setting)} using {@code orientationContext}'s
     *  orientation (for example an Activity whose window orientation differs from the process). */
    public boolean inheritsPortraitValue(Context orientationContext, Settings.Setting<?> setting) {
        Context ctx = orientationContext != null ? orientationContext : appContext;
        return SettingsStore.inheritsPortraitValue(hostPrefs, ctx, setting);
    }

    public boolean contains(Settings.Setting<?> setting) {
        return setting != null && hostPrefs.contains(setting.key);
    }

    // --- High-level accessors ---

    public String lyricsDisplayMode() {
        return get(Settings.DISPLAY_MODE);
    }


}
