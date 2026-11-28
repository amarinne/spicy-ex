package com.eza.spicyex.hooks;

import java.util.Collections;
import java.util.List;

/**
 * Pure, zero-Android placement and collision geometry for the direct-manipulation layout editor.
 *
 * <p>Owns: {@link SheetPlacement}, {@link SlotRect}, {@link ToolbarConstraints}, toolbar slot
 * scoring ({@link #chooseToolbarSlot}), target-clearance height capping
 * ({@link #capPanelHeightForTarget}), and top-inset calculation ({@link #panelTopInset}).
 * Does not own: Android views, touch gestures, or settings writes.
 */
public final class LayoutEditGeometry {
    /**
     * The share of the selected element the options panel may cover before it hides it. The
     * layout probe reads the same share, so the panel and the rule that judges it cannot drift.
     */
    public static final float SHEET_TARGET_COVER_LIMIT = 0.5f;

    private LayoutEditGeometry() {
    }

    /**
     * The screen edge the options panel is placed against until the user moves it. Kept as a plain
     * rule with no Android in it so the one decision that keeps the panel off the element it edits
     * can be unit-tested directly.
     */
    enum SheetPlacement {
        BOTTOM, TOP, START, END;

        /**
         * Picks the edge to place the panel on: the default one, unless the edited element sits on
         * the side the default would cover.
         *
         * @param overlayWidth  editor overlay width, in pixels.
         * @param overlayHeight editor overlay height, in pixels.
         * @param targetRect    the edited element's rect in overlay coordinates, or null when there
         *                      is nothing honest to measure.
         * @param sideSheet     the screen is wide enough for a side placement instead of a
         *                      bottom one.
         * @param cardMode      the now-playing card is being edited; its stage is laid out around
         *                      the default placement, so the panel stays there.
         * @return END on a wide screen, BOTTOM on a narrow one, unless the target argues otherwise.
         */
        static SheetPlacement choose(int overlayWidth, int overlayHeight, int[] targetRect,
                boolean sideSheet, boolean cardMode) {
            SheetPlacement fallback = sideSheet ? END : BOTTOM;
            if (cardMode || targetRect == null || targetRect.length < 4) return fallback;
            // A degenerate rect is as good as no reading at all: report the default rather than a
            // placement derived from a centre that is not really on screen.
            if (targetRect[2] <= targetRect[0] || targetRect[3] <= targetRect[1]) return fallback;
            if (sideSheet) {
                if (overlayWidth <= 0) return END;
                // Right half -> the panel belongs on the left, and the other way round. Comparing
                // the doubled centre (left + right) against the width keeps an element centred
                // exactly on the midline in the far half, on odd and even overlay widths alike.
                return targetRect[0] + targetRect[2] >= overlayWidth ? START : END;
            }
            if (overlayHeight <= 0) return BOTTOM;
            return targetRect[1] + targetRect[3] >= overlayHeight ? TOP : BOTTOM;
        }
    }

    public static class SlotRect {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public SlotRect(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public int width() {
            return Math.max(0, right - left);
        }

        public int height() {
            return Math.max(0, bottom - top);
        }

        public long overlapArea(SlotRect other) {
            if (other == null) return 0;
            int ox = Math.max(0, Math.min(right, other.right) - Math.max(left, other.left));
            int oy = Math.max(0, Math.min(bottom, other.bottom) - Math.max(top, other.top));
            return (long) ox * (long) oy;
        }

        /** True when the two rects overlap. Shared edges only touch, they do not overlap. */
        public boolean intersects(SlotRect other) {
            if (other == null) return false;
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }
    }

    public static final class Rect extends SlotRect {
        public Rect(int left, int top, int right, int bottom) {
            super(left, top, right, bottom);
        }
    }

    /**
     * What a candidate toolbar slot has to satisfy besides "overlap as little as possible".
     *
     * <p>Some obstacles are not a matter of degree. The top controls cluster is chrome the user
     * reads and taps: a toolbar row that lands on it hides the controls, so a slot that touches
     * one is rejected outright instead of being traded against the other obstacles by area. The
     * safe area is the part of the screen the row has to stay inside; a row that pokes out of it
     * is worse than one that does not.
     */
    public static final class ToolbarConstraints {
        /** Rectangles the toolbar row may not touch at all. */
        private final List<? extends SlotRect> forbidden;
        /** The area the toolbar row has to stay inside, or null when there is none. */
        private final SlotRect safeArea;

        public ToolbarConstraints(List<? extends SlotRect> forbidden, SlotRect safeArea) {
            this.forbidden = forbidden == null
                    ? Collections.<SlotRect>emptyList() : forbidden;
            this.safeArea = safeArea;
        }

        /** No constraints: every slot is allowed and nothing is preferred over another. */
        public static final ToolbarConstraints NONE =
                new ToolbarConstraints(Collections.<SlotRect>emptyList(), null);

        /** True when the row would touch a rect it may not touch. */
        public boolean touches(SlotRect slot) {
            if (slot == null) return false;
            for (int i = 0; i < forbidden.size(); i++) {
                SlotRect rect = forbidden.get(i);
                if (rect != null && slot.intersects(rect)) return true;
            }
            return false;
        }

        /** True when the row fits completely inside the safe area. */
        public boolean insideSafeArea(SlotRect slot) {
            if (safeArea == null || slot == null) return true;
            return slot.left >= safeArea.left && slot.top >= safeArea.top
                    && slot.right <= safeArea.right && slot.bottom <= safeArea.bottom;
        }
    }

    /**
     * Chooses the slot with the smallest total overlap area across all obstacle rects.
     * Candidate slots are evaluated in order; ties go to the earlier slot.
     */
    public static int chooseToolbarSlot(List<? extends SlotRect> slots, List<? extends SlotRect> obstacles) {
        return chooseToolbarSlot(slots, obstacles, ToolbarConstraints.NONE);
    }

    /**
     * Chooses the slot the toolbar row goes into.
     *
     * <p>A slot that touches one of the forbidden rects is rejected: the top controls cluster is
     * chrome the user reads, and a row on top of it hides the controls whatever the area
     * trade-off says. The slots that are left are compared the way they always were - the
     * smallest total overlap with the obstacles, ties to the earlier slot.
     *
     * <p>When every slot is rejected - a compact screen can have no free slot at all - the
     * least-overlapping slot is taken again, and a slot that stays inside the safe area wins over
     * one that does not.
     *
     * @param slots       the candidate slots, in preference order.
     * @param obstacles   the rects the row should overlap as little as possible.
     * @param constraints what a slot may not touch, and the area it has to stay inside.
     * @return the index of the chosen slot, or -1 when there is no slot at all.
     */
    public static int chooseToolbarSlot(List<? extends SlotRect> slots, List<? extends SlotRect> obstacles,
            ToolbarConstraints constraints) {
        if (slots == null || slots.isEmpty()) return -1;
        ToolbarConstraints rules = constraints == null ? ToolbarConstraints.NONE : constraints;
        int bestIndex = -1;
        long minOverlap = Long.MAX_VALUE;
        boolean bestInside = false;
        for (int i = 0; i < slots.size(); i++) {
            SlotRect slot = slots.get(i);
            if (rules.touches(slot)) continue;
            long totalOverlap = totalOverlap(slot, obstacles);
            boolean inside = rules.insideSafeArea(slot);
            if (bestIndex < 0 || totalOverlap < minOverlap
                    || (totalOverlap == minOverlap && inside && !bestInside)) {
                bestIndex = i;
                minOverlap = totalOverlap;
                bestInside = inside;
            }
        }
        if (bestIndex >= 0) return bestIndex;
        // Every slot touches a forbidden rect: take the least-bad one, and keep the row inside
        // the safe area when that is a choice.
        for (int i = 0; i < slots.size(); i++) {
            SlotRect slot = slots.get(i);
            long totalOverlap = totalOverlap(slot, obstacles);
            boolean inside = rules.insideSafeArea(slot);
            if (bestIndex < 0 || (inside && !bestInside)
                    || (inside == bestInside && totalOverlap < minOverlap)) {
                bestIndex = i;
                minOverlap = totalOverlap;
                bestInside = inside;
            }
        }
        return bestIndex;
    }

    private static long totalOverlap(SlotRect slot, List<? extends SlotRect> obstacles) {
        long total = 0;
        if (slot == null || obstacles == null) return 0;
        for (int j = 0; j < obstacles.size(); j++) {
            SlotRect obstacle = obstacles.get(j);
            if (obstacle != null) {
                total += slot.overlapArea(obstacle);
            }
        }
        return total;
    }

    /**
     * The height the options panel may take so that it does not hide the element it edits.
     *
     * <p>The panel is a window over the preview. It opens on the side away from the selected
     * element, but a compact screen can put that element under the panel anyway: the stacked skip
     * chip ends up where the panel's lower edge lands. When the panel would cover more than the
     * spec's share of the element, the panel's free edge stops in front of it instead: the
     * anchored edge stays where it is and the panel gets shorter.
     *
     * @param height     the panel's planned height, in pixels.
     * @param panelRect  the panel's planned rect at that height, in overlay coordinates.
     * @param targetRect the selected element's rect, or null when there is nothing to keep clear.
     * @param placement  the edge the panel is anchored to.
     * @param minHeight  the height the panel keeps even when clearing the element wants less.
     * @return the height the panel may take; never more than {@code height}.
     */
    public static int capPanelHeightForTarget(int height, int[] panelRect, int[] targetRect,
            SheetPlacement placement, int minHeight) {
        if (height <= 0 || panelRect == null || panelRect.length < 4) return height;
        if (targetRect == null || targetRect.length < 4) return height;
        if (targetRect[2] <= targetRect[0] || targetRect[3] <= targetRect[1]) return height;
        int targetArea = (targetRect[2] - targetRect[0]) * (targetRect[3] - targetRect[1]);
        if (targetArea <= 0) return height;
        int covered = rectOverlapArea(panelRect, targetRect);
        if (covered <= targetArea * SHEET_TARGET_COVER_LIMIT) return height;
        // The panel has to stop in front of the element. The anchored edge stays where it is: a
        // top-anchored panel grows downwards, so its lower edge is the one that moves; every
        // other placement grows upwards from the bottom edge, so its upper edge moves.
        int capped = placement == SheetPlacement.TOP
                ? targetRect[1] - panelRect[1]
                : panelRect[3] - targetRect[3];
        if (capped >= height) return height;
        return Math.max(0, Math.min(height, Math.max(minHeight, capped)));
    }

    private static int rectOverlapArea(int[] a, int[] b) {
        int width = Math.min(a[2], b[2]) - Math.max(a[0], b[0]);
        int height = Math.min(a[3], b[3]) - Math.max(a[1], b[1]);
        return width > 0 && height > 0 ? width * height : 0;
    }

    /**
     * The top edge a top-anchored options panel may start at.
     *
     * <p>The panel opens over the preview, so it has to stay clear of the live chrome it spans.
     * Two things live in the top band: the top controls the user reads and taps, and the editor's
     * own toolbar row when the row sits there too. Both are read from the real geometry rather
     * than from where the toolbar happens to be: a row that moved out of the band does not hand
     * the panel back the controls it was covering.
     *
     * @param baseInset     the plain screen inset, used when nothing else applies.
     * @param gap           the clear space the panel keeps from what it must not cover.
     * @param overlayHeight the overlay height, in pixels.
     * @param chrome        the live top controls' rect, or null when there is nothing to measure.
     * @param row           the editor toolbar row's rect, or null when there is no row yet.
     * @param panelLeft     the panel's left edge, in overlay coordinates.
     * @param panelRight    the panel's right edge, in overlay coordinates.
     * @return the y the panel may start at.
     */
    public static int panelTopInset(int baseInset, int gap, int overlayHeight, SlotRect chrome,
            SlotRect row, int panelLeft, int panelRight) {
        int top = baseInset;
        // The live controls only matter where the panel actually reaches: a rail on the far side
        // of a wide screen is not under the panel, and the panel does not move for it.
        if (chrome != null && chrome.bottom > 0 && chrome.bottom < overlayHeight
                && chrome.left < panelRight && chrome.right > panelLeft) {
            top = Math.max(top, chrome.bottom + gap);
        }
        // The toolbar row is the editor's own control: the panel may never cover it.
        if (row != null && row.bottom > 0 && row.bottom < overlayHeight / 2
                && row.left < panelRight && row.right > panelLeft) {
            top = Math.max(top, row.bottom + gap);
        }
        return top;
    }

}
