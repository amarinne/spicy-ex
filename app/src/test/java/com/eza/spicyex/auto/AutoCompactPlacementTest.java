package com.eza.spicyex.auto;

import org.junit.Test;
import static org.junit.Assert.*;

public class AutoCompactPlacementTest {
    private static final float W183 = AutoCompactPlacement.WIDE_THRESHOLD_18_3_DP;

    @Test public void dpSizePackAndUnpackRoundTrip() {
        long packed = AutoCompactPlacement.packDpSize(600f, 196f);
        assertEquals(600f, AutoCompactPlacement.widthDp(packed), 0.001f);
        assertEquals(196f, AutoCompactPlacement.heightDp(packed), 0.001f);
        assertTrue(Float.isNaN(AutoCompactPlacement.widthDp(9205357640488583168L)));
        assertTrue(Float.isNaN(AutoCompactPlacement.heightDp(9205357640488583168L)));
    }

    @Test public void vf3SixHundredByOneNinetySixRegressionUsesMetadataSlot() {
        // Gearhead 18.3 bucket 3 (600x196dp): Lovo.N skips both slot-2 invocations!
        assertEquals(AutoCompactPlacement.BUCKET_WIDE,
                AutoCompactPlacement.bucket(600f, 196f, W183, false));
        assertEquals(AutoCompactPlacement.BUCKET_WIDE,
                AutoCompactPlacement.bucket(600f, 196f, W183, true));
        assertFalse(AutoCompactPlacement.slot2InvokedInN(600f, 196f, W183, true, false));
        assertFalse(AutoCompactPlacement.slot2InvokedInN(600f, 196f, W183, true, true));

        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(true, 600f, 196f, W183, true, false));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(true, 600f, 196f, W183, true, true));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 790f, 196f, W183, true, false));
    }

    @Test public void preCieloBackgroundArtCardKeepsArtworkSlot() {
        // Gearhead 18.1 at 1280x720 and Gearhead 18.3 forced to Coolwalk both draw art as card
        // background (slot 2 arg null) while still laying out slot 2 on both full-height and
        // stacked half-height Coolwalk cards (>=240dp tall).
        float w181 = AutoCompactPlacement.WIDE_THRESHOLD_PRE_18_3_DP;
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 410f, 700f, w181, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 303f, 486f, W183, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 303f, 283f, W183, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 410f, 700f, W183, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 492f, 500f, W183, false, false));
        // Short 18.3 Cielo horizontal strips (<240dp) without native artwork slot still use METADATA_SLOT.
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 420f, 196f, W183, true, false));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 420f, 239f, W183, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 600f, 196f, w181, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, Float.NaN, Float.NaN, W183, false, false));
    }

    @Test public void bucketAndWideArtThresholdsMatchGearhead183ExactBoundaries() {
        // Width boundary 559 vs 560dp at height 279 vs 280dp (tallWideHeight=false).
        assertEquals(AutoCompactPlacement.BUCKET_NORMAL, AutoCompactPlacement.bucket(559f, 279f, W183, false));
        assertEquals(AutoCompactPlacement.BUCKET_WIDE, AutoCompactPlacement.bucket(560f, 279f, W183, false));
        assertEquals(AutoCompactPlacement.BUCKET_NORMAL, AutoCompactPlacement.bucket(560f, 280f, W183, false));

        // Height boundary 399 vs 400dp (tallWideHeight=true).
        assertEquals(AutoCompactPlacement.BUCKET_WIDE, AutoCompactPlacement.bucket(560f, 399f, W183, true));
        assertEquals(AutoCompactPlacement.BUCKET_TALL, AutoCompactPlacement.bucket(560f, 400f, W183, true));

        // Tall boundary 345 vs 346dp when width < 560dp.
        assertEquals(AutoCompactPlacement.BUCKET_NORMAL, AutoCompactPlacement.bucket(559f, 345f, W183, false));
        assertEquals(AutoCompactPlacement.BUCKET_TALL, AutoCompactPlacement.bucket(559f, 346f, W183, false));

        // Lovo.y wideArt boundary 648 vs 649dp and 477 vs 478dp.
        assertFalse(AutoCompactPlacement.wideArtBranch(648f, 477f, true));
        assertTrue(AutoCompactPlacement.wideArtBranch(649f, 477f, true));
        assertFalse(AutoCompactPlacement.wideArtBranch(649f, 478f, true));
        assertFalse(AutoCompactPlacement.wideArtBranch(649f, 477f, false));

        // Slot-2 invocation matrix in Lovo.N across exact boundary cells.
        assertTrue(AutoCompactPlacement.slot2InvokedInN(559f, 279f, W183, false, false));
        assertFalse(AutoCompactPlacement.slot2InvokedInN(560f, 279f, W183, false, false));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(560f, 280f, W183, false, false));
        assertFalse(AutoCompactPlacement.slot2InvokedInN(560f, 399f, W183, true, false));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(560f, 400f, W183, true, false));
        assertFalse(AutoCompactPlacement.slot2InvokedInN(648f, 196f, W183, true, true));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(649f, 196f, W183, true, true));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(559f, 345f, W183, true, true));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(559f, 346f, W183, true, true));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(649f, 477f, W183, true, true));
        assertTrue(AutoCompactPlacement.slot2InvokedInN(649f, 478f, W183, true, true));

        // Bucket 1/2 with native artwork slot keeps ARTWORK_SLOT; bucket 3 or null slot 2 uses METADATA_SLOT.
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(true, 365f, 340f, W183, true, false));
        assertEquals(AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.chooseSlotMode(true, 559f, 346f, W183, true, true));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(true, 560f, 279f, W183, false, false));
        assertEquals(AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.chooseSlotMode(false, 420f, 196f, W183, true, false));
    }

    @Test public void metadataSecondaryAndSizingFollowWideVsNarrowCardWidth() {
        assertTrue(AutoCompactPlacement.metadataAllowsSecondary(560f));
        assertTrue(AutoCompactPlacement.metadataAllowsSecondary(790f));
        assertFalse(AutoCompactPlacement.metadataAllowsSecondary(559f));
        assertFalse(AutoCompactPlacement.metadataAllowsSecondary(420f));

        assertTrue(AutoSurfaceFit.secondaryAllowed(AutoSurfaceFit.TARGET_PLAYER_META, 600f));
        assertFalse(AutoSurfaceFit.secondaryAllowed(AutoSurfaceFit.TARGET_PLAYER_META, 559f));
        assertTrue(AutoSurfaceFit.duetAllowed(AutoSurfaceFit.TARGET_PLAYER_META));
        assertFalse(AutoSurfaceFit.duetKeepsSecondary(AutoSurfaceFit.TARGET_PLAYER_META));
        assertFalse(AutoSurfaceFit.companionMayLead(AutoSurfaceFit.TARGET_PLAYER_META));
        assertEquals(18, AutoSurfaceFit.companionSp(AutoSurfaceFit.TARGET_PLAYER_META, 32));
        assertEquals(15, AutoSurfaceFit.companionSp(AutoSurfaceFit.TARGET_PLAYER_META, 24));
        assertTrue(AutoSurfaceFit.duetKeepsSecondary("player-full"));
        assertTrue(AutoSurfaceFit.companionMayLead("player"));
        assertEquals(40, AutoSurfaceFit.companionSp("player", 40));
        assertEquals(1, AutoSurfaceFit.maxMainLines(AutoSurfaceFit.TARGET_PLAYER_META));
        assertEquals(24, AutoSurfaceFit.minimumSp(AutoSurfaceFit.TARGET_PLAYER_META, false));
        assertEquals(32, AutoSurfaceFit.maximumSp(AutoSurfaceFit.TARGET_PLAYER_META, false, 600, 1f, 600f));
        assertEquals(30, AutoSurfaceFit.maximumSp(AutoSurfaceFit.TARGET_PLAYER_META, false, 420, 1f, 420f));
    }

    @Test public void suppressionGatedStrictlyOnArtworkSlotOwnership() {
        assertTrue(AutoPrototypePolicy.suppressCompactThumbnail(true, true, false, true));
        assertFalse(AutoPrototypePolicy.suppressCompactThumbnail(true, true, false, false));
        assertTrue(AutoPrototypePolicy.suppressCompactBadge(true, true, false, true));
        assertFalse(AutoPrototypePolicy.suppressCompactBadge(true, true, false, false));
    }

    @Test public void absentWeatherSkipsRecoveryWhileMissedWeatherStillRecovers() {
        // PORTRAIT_SHORT: weather card absent -> never run slot-table recovery scans.
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, false, 1000, 1000, true));
        assertFalse(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, false, 1000, 5000, true));
        // CANONICAL/WIDESCREEN cold start: weather card not absent -> recovers as before.
        assertTrue(AutoPrototypePolicy.shouldRecoverWeather(true, true, 0, false, 1000, 1000, false));
    }

    @Test public void dragFreezeHoldsLayoutDuringActiveDragAndSettlesCleanly() {
        AutoCompactPlacement.DragFreeze freeze = new AutoCompactPlacement.DragFreeze();
        assertEquals(0L, freeze.remainingSettleMs(1000));
        assertFalse(freeze.onResize(true, 600, 196, 1000));
        // Rapid drag frames within DRAG_SETTLE_MS freeze layout.
        assertTrue(freeze.onResize(true, 600, 210, 1030));
        assertTrue(freeze.onResize(true, 600, 240, 1060));
        assertTrue(freeze.isFrozen());
        // Too early to settle: remainingSettleMs reports exact reschedule delay.
        assertEquals(70L, freeze.remainingSettleMs(1150));
        assertFalse(freeze.settle(1150));
        assertTrue(freeze.isFrozen());
        // Even 1ms early due to uptimeMillis vs elapsedRealtime skew reschedules instead of hanging.
        long oneMsEarly = 1060 + AutoCompactPlacement.DRAG_SETTLE_MS - 1;
        assertEquals(1L, freeze.remainingSettleMs(oneMsEarly));
        assertFalse(freeze.settle(oneMsEarly));
        assertTrue(freeze.isFrozen());
        // Firing after the rescheduled 1ms settles and clears frozen.
        long exactSettle = oneMsEarly + 1;
        assertEquals(0L, freeze.remainingSettleMs(exactSettle));
        assertTrue(freeze.settle(exactSettle));
        assertFalse(freeze.isFrozen());
        assertEquals(0L, freeze.remainingSettleMs(exactSettle + 50));
        assertFalse(freeze.settle(exactSettle + 50));
        // Clock skew backwards must not strand frozen state.
        assertFalse(freeze.onResize(true, 600, 260, 2000));
        assertTrue(freeze.onResize(true, 600, 280, 2050));
        assertEquals(0L, freeze.remainingSettleMs(1999));
        assertTrue(freeze.settle(1999));
        assertFalse(freeze.isFrozen());
        // Collapse (0x0) resets cleanly without leaving frozen state.
        assertFalse(freeze.onResize(true, 0, 0, 2400));
        assertFalse(freeze.isFrozen());
        assertEquals(0L, freeze.remainingSettleMs(2400));
    }
}
