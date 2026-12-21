package com.eza.spicyex.auto;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** A failed row keeps native content until its text, settings, geometry, or connection changes. */
final class AutoSurfaceReadiness {
    private final Map<String, String> rejected = new HashMap<>();
    private final Map<String, Boolean> previousReady = new HashMap<>();
    private final Map<String, Long> sizes = new HashMap<>();
    private final Map<String, Long> unfit = new HashMap<>();
    private final Map<String, Geometry> geometries = new HashMap<>();
    private int connectionGeneration;

    private static final class Geometry {
        final String layout;
        final int cardId;
        final int width;
        final int height;
        final int generation;

        Geometry(String layout, int cardId, int width, int height, int generation) {
            this.layout = layout == null ? "" : layout;
            this.cardId = cardId;
            this.width = width;
            this.height = height;
            this.generation = generation;
        }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Geometry)) return false;
            Geometry g = (Geometry) other;
            return cardId == g.cardId && width == g.width && height == g.height
                    && generation == g.generation && Objects.equals(layout, g.layout);
        }

        @Override public int hashCode() {
            int r = layout.hashCode();
            r = 31 * r + cardId;
            r = 31 * r + width;
            r = 31 * r + height;
            r = 31 * r + generation;
            return r;
        }
    }

    boolean allows(String target, String row) {
        // A box that could not fit one minimum-size page stays native until the host resizes
        // it. Rows change on every line; the box does not, so retrying each row only strips
        // native content the module cannot replace.
        Long bad = unfit.get(target);
        if (bad != null && bad.equals(sizes.get(target))) return false;
        return !row.equals(rejected.get(target));
    }

    boolean reject(String target, String row) { return !row.equals(rejected.put(target, row)); }

    /** Remember the box that fit no page, not just the row that exposed it. */
    boolean reject(String target, String row, int width, int height) {
        boolean changed = reject(target, row);
        if (width <= 0 || height <= 0) return changed;
        // Native weather reports its outer box; fitting reports its padded content box.
        // Keep the measurement owner's coordinates so the next callback is not a fake resize.
        long size = sizes.computeIfAbsent(target, key -> ((long) width << 32) | (height & 0xffffffffL));
        unfit.put(target, size);
        return changed;
    }

    void layoutChanged(String target) { rejected.remove(target); unfit.remove(target); }

    /** A new car connection clears stale fit rejections from the previous session. */
    void connectionChanged(int generation) {
        if (generation == connectionGeneration) return;
        connectionGeneration = generation;
        rejected.clear();
        unfit.clear();
        geometries.clear();
    }

    /**
     * Track layout mode, card identity, dimensions, and connection generation so a rejected
     * compact box recovers after real geometry changes (expand, collapse, card swap, reconnect).
     */
    boolean geometryChanged(String target, String layout, int cardId, int width, int height, int generation) {
        if (width <= 0 || height <= 0) return false;
        Geometry next = new Geometry(layout, cardId, width, height, generation);
        Geometry previous = geometries.put(target, next);
        if (previous == null || previous.equals(next)) return false;
        boolean hadUnfit = unfit.remove(target) != null;
        boolean hadRejected = rejected.remove(target) != null;
        return hadUnfit || hadRejected;
    }

    long measuredSize(String target) { return sizes.getOrDefault(target, 0L); }

    /** A removed lyric view cannot announce that a later row is ready to mount. */
    boolean changed(String target, String row, boolean eligible) {
        boolean ready = eligible && allows(target, row);
        return ready != Boolean.TRUE.equals(previousReady.put(target, ready));
    }

    /** Native and lyric subtrees share this host measurement; remounting alone is not a resize. */
    boolean measured(String target, int width, int height) {
        if (width <= 0 || height <= 0) return false;
        long size = ((long) width << 32) | (height & 0xffffffffL);
        Long previous = sizes.put(target, size);
        if (previous == null || previous == size) return false;
        boolean hadUnfit = unfit.remove(target) != null;
        boolean hadRejected = rejected.remove(target) != null;
        return hadUnfit || hadRejected;
    }
}
