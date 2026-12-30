package com.eza.spicyex.auto;

/**
 * Pure placement policy for Android Auto compact media cards across Gearhead 17.6–18.3 (Cielo / M3E).
 *
 * <p>Selects the lyric takeover slot from the measured media card size bucket and native branch
 * rather than screen class alone:
 * <ul>
 *   <li>When {@code slot 2} is absent (e.g. Cielo wide 196dp card where album art lives in the outer
 *       row) or skipped by {@code Lovo.N} (bucket 3 with {@code !z4 && !zY}, such as 600×196dp on
 *       VinFast VF3), lyrics replace ONLY the bounded metadata container ({@code slots 0/1}) while
 *       preserving album art, M3E seekbar, and transport controls.</li>
 *   <li>When {@code slot 2} owns the card's artwork region (buckets 1/2 with native artwork slot),
 *       compact takeover continues to use the artwork slot.</li>
 * </ul>
 */
final class AutoCompactPlacement {
    static final int BUCKET_NORMAL = 1;
    static final int BUCKET_TALL = 2;
    static final int BUCKET_WIDE = 3;

    static final float WIDE_THRESHOLD_18_3_DP = 560f;
    static final float WIDE_THRESHOLD_PRE_18_3_DP = 500f;
    static final float WIDE_SECONDARY_MIN_WIDTH_DP = 560f;
    /** Cielo 18.3 horizontal media strips (~196dp tall) draw album art outside the card. */
    static final float CIELO_SHORT_STRIP_MAX_HEIGHT_DP = 240f;
    static final long DRAG_SETTLE_MS = 160L;

    enum SlotMode {
        NONE,
        ARTWORK_SLOT,
        METADATA_SLOT
    }

    private AutoCompactPlacement() {}

    /** Unpack Compose {@code DpSize.width} (high 32 bits) in dp. */
    static float widthDp(long packedDpSize) {
        if (packedDpSize == 9205357640488583168L) return Float.NaN;
        return Float.intBitsToFloat((int) (packedDpSize >>> 32));
    }

    /** Unpack Compose {@code DpSize.height} (low 32 bits) in dp. */
    static float heightDp(long packedDpSize) {
        if (packedDpSize == 9205357640488583168L) return Float.NaN;
        return Float.intBitsToFloat((int) (packedDpSize & 0xffffffffL));
    }

    /** Pack width and height dp into Compose {@code DpSize} long representation. */
    static long packDpSize(float widthDp, float heightDp) {
        return (((long) Float.floatToRawIntBits(widthDp)) << 32)
                | (Float.floatToRawIntBits(heightDp) & 0xffffffffL);
    }

    /** Mirrors Gearhead {@code Lovo.V(long, boolean)}: 3 = wide, 2 = tall, 1 = normal. */
    static int bucket(float widthDp, float heightDp, float wideThresholdDp, boolean tallWideHeight) {
        float wideMaxHeight = tallWideHeight ? 400f : 280f;
        if (widthDp >= wideThresholdDp && heightDp < wideMaxHeight) {
            return BUCKET_WIDE;
        }
        if (heightDp >= 400f || (heightDp >= 346f && widthDp < wideThresholdDp) || heightDp > widthDp) {
            return BUCKET_TALL;
        }
        return BUCKET_NORMAL;
    }

    /** Mirrors Gearhead {@code Lovo.y(long, boolean)}. */
    static boolean wideArtBranch(float widthDp, float heightDp, boolean wideArtFlag) {
        return wideArtFlag && widthDp > 648f && heightDp < 478f;
    }

    /** True iff Gearhead {@code Lovo.N} will actually invoke {@code slot 2} for this geometry. */
    static boolean slot2InvokedInN(float widthDp, float heightDp, float wideThresholdDp,
                                   boolean tallWideHeight, boolean wideArtFlag) {
        int b = bucket(widthDp, heightDp, wideThresholdDp, tallWideHeight);
        boolean tallArt = wideArtFlag && heightDp >= 346f;
        boolean wideArt = wideArtBranch(widthDp, heightDp, wideArtFlag);
        boolean topArt = (b == BUCKET_TALL || tallArt) && !wideArt;
        boolean sideArt = wideArt || (b == BUCKET_NORMAL && !tallArt);
        return topArt || sideArt;
    }

    /** Choose the owning compact lyric slot from card geometry and native artwork presence. */
    static SlotMode chooseSlotMode(boolean hasNativeArtworkSlot, float widthDp, float heightDp,
                                   float wideThresholdDp, boolean tallWideHeight, boolean wideArtFlag) {
        if (Float.isNaN(widthDp) || Float.isNaN(heightDp) || widthDp <= 0f || heightDp <= 0f) {
            return (!hasNativeArtworkSlot && wideThresholdDp >= WIDE_THRESHOLD_18_3_DP)
                    ? SlotMode.METADATA_SLOT : SlotMode.ARTWORK_SLOT;
        }
        int b = bucket(widthDp, heightDp, wideThresholdDp, tallWideHeight);
        if (b == BUCKET_WIDE) {
            return SlotMode.METADATA_SLOT;
        }
        // 18.3 Cielo draws album art outside short horizontal strips (~196dp tall, slot 2 null),
        // so only metadata exists there. Taller cards (>=240dp) with null slot 2 come from
        // Coolwalk background-art mode (pre-18.3 or 18.3 with Coolwalk UI style) where slot 2
        // is still laid out.
        if (!hasNativeArtworkSlot && wideThresholdDp >= WIDE_THRESHOLD_18_3_DP
                && heightDp < CIELO_SHORT_STRIP_MAX_HEIGHT_DP) {
            return SlotMode.METADATA_SLOT;
        }
        if (!slot2InvokedInN(widthDp, heightDp, wideThresholdDp, tallWideHeight, wideArtFlag)) {
            return SlotMode.METADATA_SLOT;
        }
        return SlotMode.ARTWORK_SLOT;
    }

    /** Wide compact metadata cards (>= 560dp) may show 1 compact reading/translation line if it fits. */
    static boolean metadataAllowsSecondary(float cardWidthDp) {
        return !Float.isNaN(cardWidthDp) && cardWidthDp >= WIDE_SECONDARY_MIN_WIDTH_DP;
    }

    /** Pure drag-freeze tracker: freezes reflow during rapid shade resizing until geometry settles. */
    static final class DragFreeze {
        private int lastWidth;
        private int lastHeight;
        private long lastChangeMs;
        private boolean frozen;

        /**
         * Record a geometry update. Returns {@code true} when layout should remain frozen
         * (caller should schedule a settle callback after {@link #DRAG_SETTLE_MS}).
         */
        boolean onResize(boolean hasMountedLayout, int width, int height, long nowMs) {
            if (width <= 0 || height <= 0) {
                reset();
                return false;
            }
            if (width == lastWidth && height == lastHeight) {
                return frozen;
            }
            boolean rapid = hasMountedLayout && lastWidth > 0 && lastHeight > 0
                    && lastChangeMs > 0 && nowMs >= lastChangeMs
                    && (nowMs - lastChangeMs) <= DRAG_SETTLE_MS;
            lastWidth = width;
            lastHeight = height;
            lastChangeMs = nowMs;
            if (rapid) {
                frozen = true;
            }
            return frozen;
        }

        /**
         * Milliseconds remaining before a frozen drag may settle, or {@code 0} when not frozen
         * or already ready to settle.
         */
        long remainingSettleMs(long nowMs) {
            if (!frozen || nowMs < lastChangeMs) return 0L;
            long elapsed = nowMs - lastChangeMs;
            return elapsed >= DRAG_SETTLE_MS ? 0L : DRAG_SETTLE_MS - elapsed;
        }

        /** Called when the settle timer fires. Returns {@code true} if the view was frozen and must re-plan. */
        boolean settle(long nowMs) {
            if (!frozen || remainingSettleMs(nowMs) > 0L) return false;
            frozen = false;
            return true;
        }

        boolean isFrozen() { return frozen; }

        void reset() {
            lastWidth = 0;
            lastHeight = 0;
            lastChangeMs = 0;
            frozen = false;
        }
    }
}
