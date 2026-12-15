package com.eza.spicyex.hooks;

import static com.eza.spicyex.hooks.NativeLyricsUtils.dp;

import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;

import com.eza.spicyex.settings.editor.EditorRows;

import java.util.function.Supplier;

/**
 * Self-contained custom overlay views rendered by {@link LyricsLayoutEditController}.
 *
 * <p>Owns: {@link MaxHeightScrollView}, {@link CornerGripView}, {@link FocusLineView}, and
 * {@link RowOutlinesView}, plus their shared selection/idle outline tokens. Does not own:
 * editor session state, gesture dispatch, or settings persistence.
 */
final class LayoutEditOverlayViews {
    /** Outline color painted on an unselected capture hairline. */
    static final int GRAY_IDLE_COLOR = 0x3DFFFFFF;
    static final int OUTLINE_SELECTED_DP = 2;
    static final int OUTLINE_IDLE_DP = 1;

    private LayoutEditOverlayViews() {
    }

    /** Caps its own height to the panel's height budget for the current placement, and scrolls the
     *  rest - a plain WRAP_CONTENT ScrollView here would still grow to fill nearly the entire
     *  available height before Android ever has reason to let it scroll, which in landscape's
     *  shorter screen means the options list running off the screen with the top bar sitting on
     *  top of it. */
    static class MaxHeightScrollView extends android.widget.ScrollView {
        /** Hard cap on the list's own height in pixels; 0 leaves it uncapped. */
        int maxHeightPx = 0;

        MaxHeightScrollView(Activity activity) {
            super(activity);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (maxHeightPx > 0
                    && View.MeasureSpec.getMode(heightMeasureSpec) != View.MeasureSpec.UNSPECIFIED) {
                int capped = Math.min(View.MeasureSpec.getSize(heightMeasureSpec), maxHeightPx);
                heightMeasureSpec = View.MeasureSpec.makeMeasureSpec(capped, View.MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /** An Apple-style curved bracket hugging the frame's actual corner point (vertex at this
     *  view's own top-left, which {@code refreshArtwork()} positions exactly on the real corner) -
     *  not a dot floating centered on top of the corner. Rounded stroke joins give the two arms a
     *  single continuous curve at the vertex instead of a sharp right angle. The view's full
     *  bounds stay the touch target; only the bracket itself is painted. */
    static final class CornerGripView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint shade = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF oval = new android.graphics.RectF();
        private final int cornerOffset;
        private final float cornerRadiusPx;

        /** iOS Control Center's resize grip: a thick, soft-white arc lying along the inside of the
         *  element's rounded bottom-right corner. {@code cornerOffset} is where that corner sits
         *  in this view (both axes); {@code cornerRadiusPx} is the element's own corner radius, so
         *  the arc follows its curve. The whole view is the touch target. */
        CornerGripView(Activity activity, int cornerOffset, float cornerRadiusPx) {
            super(activity);
            this.cornerOffset = cornerOffset;
            this.cornerRadiusPx = cornerRadiusPx;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(dp(6));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setColor(Color.argb(240, 255, 255, 255));
            shade.setStyle(android.graphics.Paint.Style.STROKE);
            shade.setStrokeWidth(dp(9));
            shade.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            shade.setColor(Color.argb(70, 0, 0, 0));
            shade.setMaskFilter(new android.graphics.BlurMaskFilter(dp(3),
                    android.graphics.BlurMaskFilter.Blur.NORMAL));
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float stroke = paint.getStrokeWidth();
            // Concentric with the element's corner curve, pulled in so the stroke sits just inside
            // the outline; tiny radii still get a readable arc.
            float r = Math.max(dp(14), Math.min(dp(30), cornerRadiusPx)) - stroke / 2f - dp(2);
            float c = cornerOffset - stroke / 2f - dp(2);
            oval.set(c - 2f * r, c - 2f * r, c, c);
            canvas.drawArc(oval, 8f, 74f, false, shade);
            canvas.drawArc(oval, 8f, 74f, false, paint);
        }
    }

    /** Focus-point line visual: four small L-shaped corner brackets (viewfinder-style, echoing
     *  {@link CornerGripView}'s curved-corner language) at the left/right ends of a thin dashed
     *  line, instead of a single flat bar spanning the full width. Purely decorative - the touch
     *  band and drag logic in {@code buildFocusHandle()} are unchanged. */
    static final class FocusLineView extends View {
        private static final int CORNER_ARM_DP = 8;
        private static final int BRACKET_HALF_HEIGHT_DP = 10;
        static final int INSET_DP = 20;
        static final int BRACKET_OUTSET_DP = 8;
        static final int MIN_EDGE_DP = 4;
        private final Supplier<ViewGroup> mountedRowsHostSupplier;
        private final android.graphics.Paint bracketPaint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint dashPaint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private boolean isSelected;
        private float lastBracketLeft = Float.NaN;
        private float lastBracketRight = Float.NaN;

        FocusLineView(Activity activity, Supplier<ViewGroup> mountedRowsHostSupplier) {
            super(activity);
            this.mountedRowsHostSupplier = mountedRowsHostSupplier;
            bracketPaint.setStyle(android.graphics.Paint.Style.STROKE);
            bracketPaint.setStrokeWidth(dp(3));
            bracketPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            bracketPaint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            bracketPaint.setColor(EditorRows.ACCENT_COLOR);
            dashPaint.setStyle(android.graphics.Paint.Style.STROKE);
            dashPaint.setStrokeWidth(dp(2));
            dashPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            dashPaint.setColor(0x99FFFFFF);
            dashPaint.setPathEffect(new android.graphics.DashPathEffect(
                    new float[]{dp(4), dp(4)}, 0));
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setSelectedState(boolean value) {
            if (isSelected == value) return;
            isSelected = value;
            bracketPaint.setColor(value ? EditorRows.ACCENT_COLOR : GRAY_IDLE_COLOR);
            bracketPaint.setStrokeWidth(dp(value ? 3 : OUTLINE_IDLE_DP));
            invalidate();
        }

        void syncBracketSpan() {
            if (getWidth() <= 0) return;
            float[] span = resolveCurrentBracketSpan();
            if (span[0] != lastBracketLeft || span[1] != lastBracketRight) {
                lastBracketLeft = span[0];
                lastBracketRight = span[1];
                invalidate();
            }
        }

        private float[] resolveCurrentBracketSpan() {
            return resolveBracketSpan(getWidth(), dp(MIN_EDGE_DP), dp(INSET_DP),
                    dp(BRACKET_OUTSET_DP), measureMountedContentSpan());
        }

        private float[] measureMountedContentSpan() {
            ViewGroup host = mountedRowsHostSupplier == null ? null : mountedRowsHostSupplier.get();
            if (host == null || host.getChildCount() == 0) return null;
            int[] myLoc = new int[2];
            getLocationOnScreen(myLoc);
            int[] rowLoc = new int[2];
            float[] span = null;
            for (int i = 0; i < host.getChildCount(); i++) {
                View row = host.getChildAt(i);
                if (row == null || row.getVisibility() != View.VISIBLE
                        || row.getWidth() <= 0 || row.getHeight() <= 0) continue;
                row.getLocationOnScreen(rowLoc);
                float left = rowLoc[0] - myLoc[0] + row.getPaddingLeft();
                float top = rowLoc[1] - myLoc[1] + row.getPaddingTop();
                float right = rowLoc[0] - myLoc[0] + row.getWidth() - row.getPaddingRight();
                float bottom = rowLoc[1] - myLoc[1] + row.getHeight() - row.getPaddingBottom();
                if (right <= left || bottom <= top) continue;
                span = mergeRowContentSpan(span, left, right);
            }
            return span;
        }

        static float[] mergeRowContentSpan(float[] current, float rowLeft, float rowRight) {
            if (rowRight <= rowLeft) return current;
            if (current == null || current.length < 2) return new float[]{rowLeft, rowRight};
            return new float[]{Math.min(current[0], rowLeft), Math.max(current[1], rowRight)};
        }

        static float[] resolveBracketSpan(int viewWidthPx, float minEdgePx, float defaultInsetPx,
                float outsetPx, float[] contentSpan) {
            float fallbackLeft = defaultInsetPx;
            float fallbackRight = viewWidthPx - defaultInsetPx;
            if (contentSpan == null || contentSpan.length < 2 || contentSpan[1] <= contentSpan[0]) {
                return new float[]{fallbackLeft, fallbackRight};
            }
            float minLeft = Math.min(minEdgePx, viewWidthPx / 2f);
            float maxRight = Math.max(minLeft, viewWidthPx - minEdgePx);
            float left = Math.max(minLeft, Math.min(maxRight, contentSpan[0] - outsetPx));
            float right = Math.max(minLeft, Math.min(maxRight, contentSpan[1] + outsetPx));
            if (right <= left) {
                return new float[]{fallbackLeft, fallbackRight};
            }
            return new float[]{left, right};
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float centerY = getHeight() / 2f;
            float arm = dp(CORNER_ARM_DP);
            float halfBracket = dp(BRACKET_HALF_HEIGHT_DP);
            float[] span = resolveCurrentBracketSpan();
            lastBracketLeft = span[0];
            lastBracketRight = span[1];
            float left = span[0];
            float right = span[1];

            android.graphics.Path corners = new android.graphics.Path();
            // Top-left / bottom-left.
            corners.moveTo(left, centerY - halfBracket + arm);
            corners.lineTo(left, centerY - halfBracket);
            corners.lineTo(left + arm, centerY - halfBracket);
            corners.moveTo(left, centerY + halfBracket - arm);
            corners.lineTo(left, centerY + halfBracket);
            corners.lineTo(left + arm, centerY + halfBracket);
            // Top-right / bottom-right.
            corners.moveTo(right, centerY - halfBracket + arm);
            corners.lineTo(right, centerY - halfBracket);
            corners.lineTo(right - arm, centerY - halfBracket);
            corners.moveTo(right, centerY + halfBracket - arm);
            corners.lineTo(right, centerY + halfBracket);
            corners.lineTo(right - arm, centerY + halfBracket);
            canvas.drawPath(corners, bracketPaint);

            // The dashed rule spans the whole screen width, so it only earns its place while the
            // focus point is what is being edited; idle, the corner brackets alone say where it is.
            if (!isSelected) return;
            float dashStart = left + arm + dp(6);
            float dashEnd = right - arm - dp(6);
            if (dashEnd > dashStart) canvas.drawLine(dashStart, centerY, dashEnd, centerY, dashPaint);
        }
    }

    /** Draws one rounded-rect outline per currently mounted lyric row, hugging each row's own
     *  text content (its bounds minus its own line-spacing padding - see hitsRowContent()) rather
     *  than one box spanning the whole scrollable column. Redraws every frame while attached so it
     *  tracks live scrolling/remounting without needing its own scroll-change plumbing - cheap:
     *  it's a handful of stroked rounded-rects, not a real layout pass. */
    static final class RowOutlinesView extends View {
        private final Supplier<ViewGroup> mountedRowsHostSupplier;
        private final Supplier<View> artSupplier;
        private final Supplier<View> trackTextSupplier;
        private final Supplier<View> chromeSupplier;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private boolean isSelected;

        RowOutlinesView(Activity activity, Supplier<ViewGroup> mountedRowsHostSupplier,
                        Supplier<View> artSupplier, Supplier<View> trackTextSupplier,
                        Supplier<View> chromeSupplier) {
            super(activity);
            this.mountedRowsHostSupplier = mountedRowsHostSupplier;
            this.artSupplier = artSupplier;
            this.trackTextSupplier = trackTextSupplier;
            this.chromeSupplier = chromeSupplier;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            setWillNotDraw(false);
        }

        void setSelectedState(boolean value) {
            if (isSelected == value) return;
            isSelected = value;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            // Only while Lyrics is the selection. A box around every mounted row, drawn at all
            // times, turned the whole screen into a grid the moment the editor opened and made
            // every other element's outline hard to pick out - and there is nothing to aim at
            // here anyway: the rows are one element, tapped anywhere, not individually editable.
            if (!isSelected) {
                postInvalidateOnAnimation();
                return;
            }
            paint.setColor(EditorRows.ACCENT_COLOR);
            paint.setStrokeWidth(dp(OUTLINE_SELECTED_DP));
            ViewGroup host = mountedRowsHostSupplier == null ? null : mountedRowsHostSupplier.get();
            if (host != null) {
                int[] myLoc = new int[2];
                getLocationOnScreen(myLoc);
                int[] rowLoc = new int[2];
                for (int i = 0; i < host.getChildCount(); i++) {
                    View row = host.getChildAt(i);
                    if (row == null || row.getWidth() <= 0 || row.getHeight() <= 0) continue;
                    row.getLocationOnScreen(rowLoc);
                    float left = rowLoc[0] - myLoc[0] + row.getPaddingLeft();
                    float top = rowLoc[1] - myLoc[1] + row.getPaddingTop();
                    float right = rowLoc[0] - myLoc[0] + row.getWidth() - row.getPaddingRight();
                    float bottom = rowLoc[1] - myLoc[1] + row.getHeight() - row.getPaddingBottom();
                    if (right <= left || bottom <= top) continue;
                    if (intersectsLiveControl(rowLoc[0] + row.getPaddingLeft(),
                            rowLoc[1] + row.getPaddingTop(),
                            rowLoc[0] + row.getWidth() - row.getPaddingRight(),
                            rowLoc[1] + row.getHeight() - row.getPaddingBottom())) continue;
                    rect.set(left, top, right, bottom);
                    canvas.drawRoundRect(rect, dp(8), dp(8), paint);
                }
            }
            postInvalidateOnAnimation();
        }

        private boolean intersectsLiveControl(int left, int top, int right, int bottom) {
            return intersects(left, top, right, bottom, artSupplier == null ? null : artSupplier.get())
                    || intersects(left, top, right, bottom,
                    trackTextSupplier == null ? null : trackTextSupplier.get())
                    || intersects(left, top, right, bottom,
                    chromeSupplier == null ? null : chromeSupplier.get());
        }

        private static boolean intersects(int left, int top, int right, int bottom, View other) {
            if (other == null || other.getVisibility() != View.VISIBLE
                    || other.getWidth() <= 0 || other.getHeight() <= 0) return false;
            int[] loc = new int[2];
            other.getLocationOnScreen(loc);
            return left < loc[0] + other.getWidth() && right > loc[0]
                    && top < loc[1] + other.getHeight() && bottom > loc[1];
        }
    }

}
