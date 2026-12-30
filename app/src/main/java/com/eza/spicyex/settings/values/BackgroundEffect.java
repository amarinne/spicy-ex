package com.eza.spicyex.settings.values;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The user-selected background effect. Fixed effects persist by stable shader id and group by
 * visual family in both pickers; Random resolves once per song from the nonempty pool.
 */
public enum BackgroundEffect implements StoredValue {
    // Artwork (cover-driven)
    KAWARP("kawarp", "Kawarp", Family.ARTWORK, "Kawarp"),
    WATER("water", "Water", Family.ARTWORK),
    GEM_SMOKE("gem-smoke", "Gem Smoke", Family.ARTWORK),

    // Fluid (flowing color, fabric, and noise fields)
    MESH_GRADIENT("mesh-gradient", "Mesh Gradient", Family.FLUID, "Mesh Gradient"),
    SILK("silk", "Silk", Family.FLUID, "smoke"),
    WARP("warp", "Warp", Family.FLUID),
    SWIRL("swirl", "Swirl", Family.FLUID),
    SIMPLEX_NOISE("simplex-noise", "Simplex Noise", Family.FLUID),
    PERLIN_NOISE("perlin-noise", "Perlin Noise", Family.FLUID),
    SMOKE_RING("smoke-ring", "Smoke Ring", Family.FLUID),

    // Material (glass, grain, panels, and light)
    RIBBED_GLASS("ribbed-glass", "Ribbed Glass", Family.MATERIAL),
    GRAIN_GRADIENT("grain-gradient", "Grain Gradient", Family.MATERIAL, "grain"),
    COLOR_PANELS("color-panels", "Color Panels", Family.MATERIAL),
    GOD_RAYS("god-rays", "God Rays", Family.MATERIAL),

    // Geometry (cells, orbs, blobs, and webs)
    VORONOI("voronoi", "Voronoi", Family.GEOMETRY),
    DOT_ORBIT("dot-orbit", "Dot Orbit", Family.GEOMETRY),
    METABALLS("metaballs", "Metaballs", Family.GEOMETRY),
    NEURO_NOISE("neuro-noise", "Neuro Noise", Family.GEOMETRY),

    // Minimal (edge-focused motion)
    PULSING_BORDER("pulsing-border", "Pulsing Border", Family.MINIMAL),

    RANDOM("random", "Random", null, "Random");

    /** Visual family used to group fixed presets in both background pickers. */
    public enum Family {
        ARTWORK("artwork", "Artwork"),
        FLUID("fluid", "Fluid"),
        MATERIAL("material", "Material"),
        GEOMETRY("geometry", "Geometry"),
        MINIMAL("minimal", "Minimal");

        private final String key;
        private final String displayLabel;

        Family(String key, String displayLabel) {
            this.key = key;
            this.displayLabel = displayLabel;
        }

        public String key() {
            return key;
        }

        public String displayLabel() {
            return displayLabel;
        }
    }

    /** The value used when the stored label is unknown or absent. */
    public static final BackgroundEffect DEFAULT = KAWARP;

    private final String stableId;
    private final String displayLabel;
    private final Family family;
    private final List<String> legacyLabels;

    BackgroundEffect(String stableId, String displayLabel, Family family, String... legacyLabels) {
        this.stableId = stableId;
        this.displayLabel = displayLabel;
        this.family = family;
        this.legacyLabels = Collections.unmodifiableList(Arrays.asList(legacyLabels));
    }

    @Override
    public String storedLabel() {
        return stableId;
    }

    @Override
    public boolean isDefault() {
        return this == DEFAULT;
    }

    @Override
    public List<String> legacyLabels() {
        return legacyLabels;
    }

    /** The stable shader id; Random has no shader of its own. */
    public String stableId() {
        return stableId;
    }

    /** The English fallback label; resources localize the display. */
    public String displayLabel() {
        return displayLabel;
    }

    /** Visual family for picker grouping; null for {@link #RANDOM}. */
    public Family family() {
        return family;
    }

    public boolean isRandom() {
        return this == RANDOM;
    }

    public boolean isFixed() {
        return this != RANDOM;
    }

    /** The user-facing fixed choices, ordered by visual family. */
    public static List<BackgroundEffect> fixedValues() {
        List<BackgroundEffect> values = new ArrayList<>();
        for (BackgroundEffect effect : values()) {
            if (effect.isFixed()) values.add(effect);
        }
        return Collections.unmodifiableList(values);
    }

    /** True for the standalone OKLab textured-gradient presets (not backed by Paper catalog). */
    public boolean isTexturedGradient() {
        return this == RIBBED_GLASS || this == SILK;
    }

    /** The selectable Paper shaders, excluding Kawarp, textured gradients, and Random. */
    public static List<BackgroundEffect> paperValues() {
        List<BackgroundEffect> values = new ArrayList<>();
        for (BackgroundEffect effect : values()) {
            if (effect != KAWARP && !effect.isTexturedGradient() && effect.isFixed()) {
                values.add(effect);
            }
        }
        return Collections.unmodifiableList(values);
    }

    /** The picker order: Random first, then the fixed effects in family order. */
    public static List<BackgroundEffect> pickerValues() {
        List<BackgroundEffect> values = new ArrayList<>();
        values.add(RANDOM);
        values.addAll(fixedValues());
        return Collections.unmodifiableList(values);
    }

    /** Every canonical stored id, in declaration order. */
    public static List<String> stableIds() {
        List<String> ids = new ArrayList<>();
        for (BackgroundEffect effect : values()) {
            ids.add(effect.stableId);
        }
        return Collections.unmodifiableList(ids);
    }

    /** Canonical ids plus the legacy/merged labels older releases stored. */
    public static List<String> allowedLabels() {
        Set<String> labels = new LinkedHashSet<>(stableIds());
        for (BackgroundEffect effect : values()) labels.addAll(effect.legacyLabels);
        return Collections.unmodifiableList(new ArrayList<>(labels));
    }

    public static String defaultStableId() {
        return DEFAULT.stableId;
    }

    /** A fixed effect by stable id or a display/legacy label; null for Random or unknown input. */
    public static BackgroundEffect fixedFromText(String raw) {
        BackgroundEffect effect = fromText(raw);
        return effect == null || effect.isRandom() ? null : effect;
    }

    /** An effect by stable id or a display/legacy label; null when unknown. */
    public static BackgroundEffect fromText(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty()) return null;
        for (BackgroundEffect effect : values()) {
            if (effect.stableId.equals(value)) return effect;
        }
        for (BackgroundEffect effect : values()) {
            if (effect.displayLabel.equalsIgnoreCase(value)) return effect;
            for (String legacy : effect.legacyLabels) {
                if (legacy.equalsIgnoreCase(value)) return effect;
            }
        }
        String normalized = value.toLowerCase(Locale.ROOT).replace('_', '-');
        for (BackgroundEffect effect : values()) {
            if (effect.stableId.equals(normalized)) return effect;
            for (String legacy : effect.legacyLabels) {
                if (legacy.equalsIgnoreCase(normalized)) return effect;
            }
        }
        return null;
    }
}
