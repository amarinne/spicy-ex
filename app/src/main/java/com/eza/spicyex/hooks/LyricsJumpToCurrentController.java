package com.eza.spicyex.hooks;

import static com.eza.spicyex.hooks.NativeLyricsUtils.dp;
import static com.eza.spicyex.hooks.NativeIconButtons.applyPressScale;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.eza.spicyex.ui.SettingsUiStrings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.lyrics.render.LyricsTextFactory;
import com.eza.spicyex.settings.values.ChipPosition;
import com.eza.spicyex.settings.values.ChipStyle;
import com.eza.spicyex.settings.values.FollowChipIcon;
import com.eza.spicyex.ui.Motion;

/** Owns the floating "jump back to active lyric" affordance. */
final class LyricsJumpToCurrentController {
    private static final int MOTION_OFFSET_DP = 8;
    private static final int SIDE_MARGIN_DP = NativeLyricsUtils.EDGE_BUTTON_MARGIN_DP;
    private static final int ICON_DP = 18;
    private static final long COLLAPSE_DURATION_MS = 320L;

    private final SpotifyPlusConfig config;
    private final String followLabel;
    private final TextView button;
    private final PillProgressDrawable progressDrawable = new PillProgressDrawable();
    private final WaveformIconDrawable waveIcon = new WaveformIconDrawable();
    private final Runnable collapse = this::collapseToIcon;
    private ValueAnimator widthAnimator;
    private ChipStyle style = ChipStyle.DEFAULT;
    private ChipPosition position = ChipPosition.DEFAULT;
    private FollowChipIcon icon = FollowChipIcon.DEFAULT;
    /** Adaptive arrow direction: false = down (viewport above target), true = up (below). */
    private boolean pointingUp;
    /** Whether the chip is currently showing the icon alone (vs the labelled pill). */
    private boolean iconCollapsed;
    private final ShowTransitionState showState = new ShowTransitionState();
    private boolean editingForcedVisible;
    /** Latest real follow-state request, tracked even while the editor pins the preview visible. */
    private boolean requestedShown;

    private LyricsJumpToCurrentController(SpotifyPlusConfig config, TextView button,
            String followLabel) {
        this.config = config;
        this.button = button;
        this.followLabel = followLabel;
    }

    static LyricsJumpToCurrentController attach(
            Activity activity,
            FrameLayout parent,
            LyricsTextFactory textFactory,
            SpotifyPlusConfig config,
            SettingsUiStrings strings,
            Runnable onClick
    ) {
        TextView view = textFactory.createChip(activity, "");
        view.setTextSize(13);
        view.setAlpha(0f);
        view.setVisibility(View.GONE);
        view.setElevation(dp(8));
        applyPressScale(view);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(FloatingChipMetrics.HEIGHT_DP),
                Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, dp(SIDE_MARGIN_DP), dp(24));
        parent.addView(view, lp);

        LyricsJumpToCurrentController controller =
                new LyricsJumpToCurrentController(config, view,
                        strings == null ? "Follow lyrics"
                                : strings.get("lyrics_follow_chip_label", "Follow lyrics"));
        view.setBackground(controller.progressDrawable);
        controller.onPreferenceChanged();
        view.setOnClickListener(v -> {
            controller.update(false);
            if (onClick != null) onClick.run();
        });
        return controller;
    }

    /** Re-applies the editor-owned style, icon, and horizontal anchor. */
    void onPreferenceChanged() {
        LyricsShellChromeConfig chrome = config == null ? null : LyricsShellChromeConfig.read(config);
        style = chrome == null ? ChipStyle.DEFAULT : chrome.followChipStyle;
        position = chrome == null ? ChipPosition.DEFAULT : chrome.followChipPosition;
        icon = chrome == null ? FollowChipIcon.DEFAULT : chrome.followChipIcon;
        if (!isAdaptiveIcon(icon)) pointingUp = false;
        applyPosition();
        if (button.getVisibility() == View.VISIBLE) applyStyle(false);
    }

    /** Whether the chip shows the direction-following arrow (vs a fixed glyph). */
    static boolean isAdaptiveIcon(FollowChipIcon icon) {
        return icon == FollowChipIcon.ADAPTIVE_ARROW;
    }

    static boolean isWaveformIcon(FollowChipIcon icon) {
        return icon == FollowChipIcon.WAVEFORM;
    }

    /**
     * Which way the adaptive arrow points: down when the viewport sits above the current lyric
     * target (the song is below), up when below it. Compares the exact desired scroll target
     * against the live scroll position - not an active-index guess - so it stays right while
     * coasting on a spring. Within 2px counts as above (down), matching the scroll snap below
     * which a smaller delta jumps without animating.
     */
    static boolean shouldPointUp(int currentScrollY, int desiredScrollTarget) {
        return currentScrollY > desiredScrollTarget + 2;
    }

    static String arrowGlyph(boolean pointingUp) {
        return pointingUp ? "↑" : "↓";
    }

    /**
     * Updates the adaptive arrow direction. No-op unless the icon is the adaptive arrow; the
     * glyph refreshes in place without restarting the label-pill collapse timer.
     */
    void setPointingUp(boolean up) {
        if (!isAdaptiveIcon(icon)) return;
        if (pointingUp == up) return;
        pointingUp = up;
        if (button.getVisibility() != View.VISIBLE || isWaveformIcon(icon)) return;
        refreshArrowGlyph();
    }

    private void refreshArrowGlyph() {
        String arrow = arrowGlyph(pointingUp);
        if (iconCollapsed) {
            if (!arrow.equals(button.getText().toString())) button.setText(arrow);
        } else {
            String expanded = arrow + " " + followLabel;
            if (!expanded.equals(button.getText().toString())) button.setText(expanded);
        }
    }

    private void applyPosition() {
        ViewGroup.LayoutParams raw = button.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        if (position == ChipPosition.LEFT) {
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            lp.leftMargin = dp(SIDE_MARGIN_DP);
            lp.rightMargin = 0;
} else if (position == ChipPosition.CENTER) {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.leftMargin = 0;
            lp.rightMargin = 0;
        } else {
            lp.gravity = Gravity.BOTTOM | Gravity.END;
            lp.leftMargin = 0;
            lp.rightMargin = dp(SIDE_MARGIN_DP);
        }
        button.setLayoutParams(lp);
    }

    private void applyStyle(boolean appearing) {
        button.removeCallbacks(collapse);
        if (style == ChipStyle.ICON) {
            applyCollapsed(true);
        } else {
            applyCollapsed(false);
            if (style != ChipStyle.LABEL) {
                button.postDelayed(collapse, appearing ? FloatingChipMetrics.COLLAPSE_DELAY_MS : FloatingChipMetrics.COLLAPSE_DELAY_MS / 2);
            }
        }
    }

    private void applyCollapsed(boolean collapsed) {
        cancelWidthAnimation();
        iconCollapsed = collapsed;
        button.setContentDescription(followLabel);
        if (isWaveformIcon(icon)) {
            button.setText(collapsed ? "" : followLabel);
            waveIcon.setBounds(0, 0, dp(ICON_DP), dp(ICON_DP));
            button.setCompoundDrawablesRelative(waveIcon, null, null, null);
            button.setCompoundDrawablePadding(collapsed ? 0 : dp(8));
            // With no text the glyph sits at the start edge, not centred: the padding centres it.
            int iconInset = (dp(FloatingChipMetrics.HEIGHT_DP) - dp(ICON_DP)) / 2;
            button.setPaddingRelative(collapsed ? iconInset : dp(16), 0, collapsed ? 0 : dp(18), 0);
        } else {
            // Arrow modes reuse the old down glyph ("↓") as text; adaptive adds its "↑" pair.
            button.setCompoundDrawablesRelative(null, null, null, null);
            button.setCompoundDrawablePadding(0);
            String arrow = arrowGlyph(isAdaptiveIcon(icon) && pointingUp);
            if (collapsed) {
                button.setText(arrow);
                button.setPadding(0, 0, 0, 0);
            } else {
                button.setText(arrow + " " + followLabel);
                button.setPadding(dp(16), 0, dp(16), 0);
            }
        }
        ViewGroup.LayoutParams lp = button.getLayoutParams();
        if (lp != null) {
            lp.width = collapsed ? dp(FloatingChipMetrics.HEIGHT_DP) : ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.height = dp(FloatingChipMetrics.HEIGHT_DP);
            button.setLayoutParams(lp);
        }
    }

    /** The label pill narrows to the round icon, its text fading as it goes. */
    private void collapseToIcon() {
        if (button.getVisibility() != View.VISIBLE) return;
        int startWidth = button.getWidth();
        int endWidth = dp(FloatingChipMetrics.HEIGHT_DP);
        if (startWidth <= endWidth || widthAnimator != null || !Motion.animationsEnabled()) {
            applyCollapsed(true);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofInt(startWidth, endWidth);
        animator.setDuration(Motion.dur(COLLAPSE_DURATION_MS));
        animator.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.1f, 1f));
        animator.addUpdateListener(a -> {
            int width = (Integer) a.getAnimatedValue();
            ViewGroup.LayoutParams lp = button.getLayoutParams();
            if (lp == null) return;
            lp.width = width;
            button.setLayoutParams(lp);
            float progress = (float) (startWidth - width) / Math.max(1, startWidth - endWidth);
            button.setTextColor(Color.argb(Math.round(255 * Math.max(0f, 1f - progress * 1.6f)),
                    255, 255, 255));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator animation) { cancelled = true; }
            @Override public void onAnimationEnd(Animator animation) {
                if (widthAnimator == animation) widthAnimator = null;
                button.setTextColor(Color.WHITE);
                if (!cancelled && button.getVisibility() == View.VISIBLE) applyCollapsed(true);
            }
        });
        widthAnimator = animator;
        animator.start();
    }

    private void cancelWidthAnimation() {
        ValueAnimator animator = widthAnimator;
        widthAnimator = null;
        if (animator != null) {
            animator.cancel();
            button.setTextColor(Color.WHITE);
        }
    }

    void update(boolean show) {
        requestedShown = show;
        applyShown(LyricsLayoutEditorRuntimePolicy.chipShouldBeVisible(
                requestedShown, editingForcedVisible));
    }

    private void applyShown(boolean show) {
        showState.apply(show, Motion.animationsEnabled(), showTarget);
    }

    private final ShowTarget showTarget = new ShowTarget() {
        @Override public boolean isVisible() {
            return button.getVisibility() == View.VISIBLE;
        }

        @Override public float alpha() {
            return button.getAlpha();
        }

        @Override public void snapAlpha(float alpha) {
            button.setAlpha(alpha);
        }

        @Override public void prepareShow() {
            applyStyle(true);
            button.animate().setListener(null).cancel();
        }

        @Override public void snapShown() {
            button.setVisibility(View.VISIBLE);
            button.setAlpha(0.92f);
            button.setScaleX(1f);
            button.setScaleY(1f);
            button.setTranslationY(0f);
        }

        @Override public void animateEnter(Runnable onFinished) {
            button.setVisibility(View.VISIBLE);
            button.setScaleX(0.8f);
            button.setScaleY(0.8f);
            button.setAlpha(0f);
            button.setTranslationY(dp(MOTION_OFFSET_DP));
            button.animate()
                    .alpha(0.92f)
                    .translationY(0f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(Motion.dur(300))
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f))
                    .setListener(showFinishListener(onFinished))
                    .start();
        }

        @Override public void animateResume(Runnable onFinished) {
            button.animate()
                    .alpha(0.92f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(Motion.dur(180))
                    .setListener(showFinishListener(onFinished))
                    .start();
        }

        @Override public void prepareHide() {
            button.removeCallbacks(collapse);
            cancelWidthAnimation();
        }

        @Override public void cancelAnimation() {
            button.animate().setListener(null).cancel();
        }

        @Override public void snapHidden() {
            button.setVisibility(View.GONE);
            button.setAlpha(0f);
            button.setScaleX(1f);
            button.setScaleY(1f);
            button.setTranslationY(0f);
        }

        @Override public void animateHide(java.util.function.BooleanSupplier isStillHidden) {
            button.animate()
                    .alpha(0f)
                    .scaleX(0.7f)
                    .scaleY(0.7f)
                    .translationY(dp(MOTION_OFFSET_DP))
                    .setDuration(Motion.dur(220))
                    .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f))
                    .setListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator animation) {
                            button.animate().setListener(null);
                            if (isStillHidden.getAsBoolean()) {
                                button.setVisibility(View.GONE);
                                button.setScaleX(1f);
                                button.setScaleY(1f);
                                button.setTranslationY(0f);
                            }
                        }
                    })
                    .start();
        }
    };

    private AnimatorListenerAdapter showFinishListener(Runnable onFinished) {
        return new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                button.animate().setListener(null);
                onFinished.run();
            }

            @Override public void onAnimationCancel(Animator animation) {
                button.animate().setListener(null);
                onFinished.run();
            }
        };
    }

    interface ShowTarget {
        boolean isVisible();
        float alpha();
        void snapAlpha(float alpha);
        void prepareShow();
        void snapShown();
        void animateEnter(Runnable onFinished);
        void animateResume(Runnable onFinished);
        void prepareHide();
        void cancelAnimation();
        void snapHidden();
        void animateHide(java.util.function.BooleanSupplier isStillHidden);
    }

    /** Owns show/hide transition state so per-frame update(true) does not fight an active fade-in. */
    static final class ShowTransitionState {
        private boolean shown;
        private boolean showAnimating;
        private int showAnimGeneration;

        boolean isShown() {
            return shown;
        }

        boolean isShowAnimating() {
            return showAnimating;
        }

        void apply(boolean show, boolean animationsEnabled, ShowTarget target) {
            boolean wasShown = shown;
            if (show == wasShown) {
                if (show && !showAnimating && target.isVisible() && target.alpha() < 0.9f) {
                    target.snapAlpha(0.92f);
                }
                return;
            }
            shown = show;
            showAnimGeneration++;
            showAnimating = false;
            if (show) {
                target.prepareShow();
                if (!animationsEnabled) {
                    target.snapShown();
                } else {
                    int generation = showAnimGeneration;
                    showAnimating = true;
                    Runnable onFinished = () -> {
                        if (showAnimGeneration == generation) {
                            showAnimating = false;
                        }
                    };
                    if (!target.isVisible()) {
                        target.animateEnter(onFinished);
                    } else {
                        target.animateResume(onFinished);
                    }
                }
            } else {
                target.prepareHide();
                if (target.isVisible()) {
                    target.cancelAnimation();
                    if (!animationsEnabled) {
                        target.snapHidden();
                    } else {
                        target.animateHide(() -> !shown);
                    }
                }
            }
        }
    }

    void setProgress(float value) {
        if (button.getBackground() != progressDrawable) {
            button.setBackground(progressDrawable);
        }
        progressDrawable.setProgress(value);
    }

    void fadeProgress() {
        progressDrawable.fadeOut();
    }

    /** The real on-screen chip, for the layout editor's tap/outline overlay. */
    View view() {
        return button;
    }

    /** Layout editor preview: shows the chip even with follow-state not actually away from the
     *  active line right now, so its position can still be edited. A no-op if real follow-state
     *  already has it showing - {@link #restoreAfterEditing()} must never hide that. */
    void showForEditing() {
        editingForcedVisible = true;
        applyShown(LyricsLayoutEditorRuntimePolicy.chipShouldBeVisible(
                requestedShown, editingForcedVisible));
    }

    /** Pairs with {@link #showForEditing()}: hides the chip again only if this controller was the
     *  one that forced it visible. */
    void restoreAfterEditing() {
        if (!editingForcedVisible) return;
        editingForcedVisible = false;
        applyShown(LyricsLayoutEditorRuntimePolicy.chipShouldBeVisible(
                requestedShown, editingForcedVisible));
    }

    /** Raises the chip above the bottom track-info readout (bottom mode) or restores it. */
    void setBottomMarginDp(int marginDp) {
        ViewGroup.LayoutParams lp = button.getLayoutParams();
        if (!(lp instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
        int target = dp(marginDp);
        if (flp.bottomMargin != target) {
            flp.bottomMargin = target;
            button.setLayoutParams(flp);
        }
    }

    /** Audio-waveform glyph: five rounded bars of varied height, centred. */
    private static final class WaveformIconDrawable extends Drawable {
        private static final float[] HEIGHTS = {0.38f, 0.7f, 1f, 0.62f, 0.3f};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        WaveformIconDrawable() {
            paint.setColor(Color.WHITE);
        }

        @Override public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            int n = HEIGHTS.length;
            float slot = b.width() / (float) n;
            float bar = slot * 0.5f;
            for (int i = 0; i < n; i++) {
                float h = b.height() * HEIGHTS[i];
                float cx = b.left + slot * (i + 0.5f);
                float cy = b.exactCenterY();
                canvas.drawRoundRect(cx - bar / 2f, cy - h / 2f, cx + bar / 2f, cy + h / 2f,
                        bar / 2f, bar / 2f, paint);
            }
        }

        @Override public int getIntrinsicWidth() { return dp(ICON_DP); }
        @Override public int getIntrinsicHeight() { return dp(ICON_DP); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {
            paint.setColorFilter(filter);
        }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /**
     * The chip's countdown fill. It follows the countdown as it rises; when the countdown drops
     * (a touch on the list restarts it) the fill drains back instead of vanishing; and when
     * playback pauses it dissolves like mist - its edge softens and spreads while it fades - all
     * inside the pill's outline.
     */
    private static final class PillProgressDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fog = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path clip = new android.graphics.Path();
        private final RectF bounds = new RectF();
        private float progress;
        /** 0 = plain fill, 1 = fully dissolved. */
        private float mist;
        private ValueAnimator drainAnimator;
        private float drainTarget = -1f;
        private ValueAnimator mistAnimator;

        PillProgressDrawable() {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            stroke.setColor(Color.argb(52, 255, 255, 255));
        }

        void setProgress(float value) {
            float next = Math.max(0f, Math.min(1f, value));
            if (mist > 0f) {
                // Playing again after a pause: the dissolved fill starts over from here.
                cancelMist();
                mist = 0f;
                progress = next;
                invalidateSelf();
                return;
            }
            if (drainAnimator != null) {
                // Draining toward a lower value: let it finish unless the countdown has risen
                // past what is shown again.
                if (next <= progress + 0.005f) return;
                cancelDrain();
            }
            if (next < progress - 0.02f) {
                drainTo(next);
                return;
            }
            progress = next;
            invalidateSelf();
        }

        /** Playback paused: the fill dissolves. */
        void fadeOut() {
            if (progress <= 0.001f || mist >= 1f || mistAnimator != null) return;
            cancelDrain();
            if (!Motion.animationsEnabled()) {
                mist = 1f;
                invalidateSelf();
                return;
            }
            ValueAnimator animator = ValueAnimator.ofFloat(mist, 1f);
            mistAnimator = animator;
            animator.setDuration(Motion.dur(700L));
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f));
            animator.addUpdateListener(a -> {
                mist = (Float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (mistAnimator == animation) mistAnimator = null;
                }
            });
            animator.start();
        }

        private void drainTo(float target) {
            if (drainAnimator != null && Math.abs(drainTarget - target) < 0.005f) return;
            cancelDrain();
            if (!Motion.animationsEnabled()) {
                progress = target;
                invalidateSelf();
                return;
            }
            ValueAnimator animator = ValueAnimator.ofFloat(progress, target);
            drainAnimator = animator;
            drainTarget = target;
            // A longer fill takes a little longer to drain, never sluggishly.
            animator.setDuration(Motion.dur(Math.round(180L + 220L * (progress - target))));
            animator.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.1f, 1f));
            animator.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (drainAnimator == animation) {
                        drainAnimator = null;
                        drainTarget = -1f;
                    }
                }
            });
            animator.start();
        }

        private void cancelDrain() {
            ValueAnimator animator = drainAnimator;
            drainAnimator = null;
            drainTarget = -1f;
            if (animator != null) animator.cancel();
        }

        private void cancelMist() {
            ValueAnimator animator = mistAnimator;
            mistAnimator = null;
            if (animator != null) animator.cancel();
        }

        @Override public void draw(Canvas canvas) {
            bounds.set(getBounds());
            float radius = Math.min(bounds.width(), bounds.height()) * 0.5f;
            fill.setShader(null);
            fill.setColor(Color.argb(48, 255, 255, 255));
            canvas.drawRoundRect(bounds, radius, radius, fill);
            if (progress > 0f && mist < 1f) {
                // Clipped to the pill: a plain rectangle inside the clip, since rounding the
                // partial fill itself makes its left edge swell out of the button.
                clip.rewind();
                clip.addRoundRect(bounds, radius, radius, android.graphics.Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clip);
                float right = bounds.left + bounds.width() * progress;
                int alpha = Math.round(35 + 25 * progress);
                if (mist <= 0f) {
                    fill.setColor(Color.argb(alpha, 255, 255, 255));
                    canvas.drawRect(bounds.left, bounds.top, right, bounds.bottom, fill);
                } else {
                    // Mist: the edge feathers out to the right as it spreads, the body thins
                    // from the left, and the whole of it fades.
                    float spread = bounds.width() * 0.45f * mist;
                    float fade = (float) Math.pow(1f - mist, 1.6f);
                    int body = Math.round(alpha * fade);
                    int thin = Math.round(alpha * fade * (1f - 0.6f * mist));
                    fog.setShader(new android.graphics.LinearGradient(
                            bounds.left, 0f, right + spread, 0f,
                            new int[]{Color.argb(thin, 255, 255, 255), Color.argb(body, 255, 255, 255),
                                    Color.argb(0, 255, 255, 255)},
                            new float[]{0f, Math.max(0.05f, Math.min(0.95f,
                                    (right - bounds.left) / Math.max(1f, right + spread - bounds.left)
                                            * (1f - 0.5f * mist))), 1f},
                            android.graphics.Shader.TileMode.CLAMP));
                    canvas.drawRect(bounds.left, bounds.top, right + spread, bounds.bottom, fog);
                }
                canvas.restore();
            }
            canvas.drawRoundRect(bounds, radius, radius, stroke);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); stroke.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {
            fill.setColorFilter(filter); fog.setColorFilter(filter); stroke.setColorFilter(filter);
        }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
