package com.eza.spicyex.hooks;

import static com.eza.spicyex.hooks.NativeLyricsUtils.dp;
import static com.eza.spicyex.lyrics.LyricUtils.safe;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.lyrics.render.LyricsSkeletonView;
import com.eza.spicyex.lyrics.render.LyricsTextFactory;
import com.eza.spicyex.lyrics.providers.LyricsErrorSentences;
import com.eza.spicyex.ui.Motion;
import com.eza.spicyex.ui.SettingsUiStrings;
import com.eza.spicyex.ui.UiLanguage;
import com.eza.spicyex.xposed.platform.XpLog;

/** Builds loading rows and quiet empty states for the fullscreen lyric surface. */
final class LyricsShellEmptyStateController {
    /** Wait before revealing a source-stage label so fast/cached loads stay purely visual. */
    static final long STAGE_REVEAL_DELAY_MS = 700L;

    private final Activity activity;
    private final SpotifyPlusConfig config;
    private final LyricsTextFactory textFactory;
    private TextView activeStageView;
    private TextView activeLoadingTextView;
    private String pendingStageLabel = "";
    private boolean stageRevealEligible;
    private Runnable revealStageRunnable;

    LyricsShellEmptyStateController(
            Activity activity,
            SpotifyPlusConfig config,
            LyricsTextFactory textFactory
    ) {
        this.activity = activity;
        this.config = config;
        this.textFactory = textFactory;
    }

    void showLoading(ScrollView lyricsScroll, LinearLayout lyricsColumn, String message) {
        showLoading(lyricsScroll, lyricsColumn, message, 0.5f, 0);
    }

    /**
     * @param anchorFraction where the current line rests (the focus position), so the skeleton
     *                       starts where the lyrics will rather than always at the middle
     * @param sideInsetPx    the side margin the lyric rows keep
     */
    void showLoading(ScrollView lyricsScroll, LinearLayout lyricsColumn, String message,
                     float anchorFraction, int sideInsetPx) {
        clearLoadingStageViews();
        lyricsColumn.removeAllViews();
        if (config.get(Settings.SHOW_SKELETON)) {
            LinearLayout container = new LinearLayout(activity);
            container.setOrientation(LinearLayout.VERTICAL);

            TextView stage = textFactory.createText(
                    activity,
                    "",
                    13,
                    Color.argb(176, 255, 255, 255),
                    textFactory.resolveTypeface(false));
            stage.setSingleLine(true);
            stage.setPadding(Math.max(0, sideInsetPx) + dp(6), 0, Math.max(0, sideInsetPx) + dp(6), dp(12));
            stage.setAlpha(0f);
            stage.setVisibility(View.INVISIBLE);
            container.addView(stage, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            LyricsSkeletonView skeleton = new LyricsSkeletonView(activity);
            skeleton.setHorizontalInsetPx(sideInsetPx);
            container.addView(skeleton, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams containerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            containerLp.topMargin = loadingTopMargin(
                    lyricsScroll.getHeight(), lyricsScroll.getPaddingTop(), anchorFraction);
            lyricsColumn.addView(container, containerLp);
            alignLoadingStart(lyricsScroll, lyricsColumn, container, anchorFraction);
            skeleton.setAlpha(1f);

            activeStageView = stage;
            stageRevealEligible = false;
            pendingStageLabel = "";
            Runnable reveal = () -> {
                if (activeStageView != stage || !stage.isAttachedToWindow()) return;
                stageRevealEligible = true;
                applyStageToView();
            };
            revealStageRunnable = reveal;
            stage.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) {
                    v.removeCallbacks(reveal);
                    if (activeStageView == stage) clearLoadingStageViews();
                }
            });
            stage.postDelayed(reveal, STAGE_REVEAL_DELAY_MS);
            return;
        }
        TextView loading = textFactory.createText(
                activity,
                message,
                22,
                Color.rgb(179, 179, 179),
                textFactory.resolveTypeface(true));
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(dp(16), dp(100), dp(16), dp(16));
        lyricsColumn.addView(loading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        loading.setAlpha(1f);
        activeLoadingTextView = loading;
    }

    /** Updates the quiet provider stage text while the fullscreen loading view is mounted. */
    void updateLoadingStage(String sourceName) {
        if (sourceName == null || sourceName.trim().isEmpty()) return;
        SettingsUiStrings strings = UiLanguage.strings(activity, config.get(Settings.UI_LANGUAGE));
        String formatted = formatLoadingStage(strings, sourceName);
        if (formatted.isEmpty()) return;
        pendingStageLabel = formatted;
        if (activeLoadingTextView != null && activeLoadingTextView.isAttachedToWindow()) {
            activeLoadingTextView.setText(formatted);
            return;
        }
        applyStageToView();
    }

    static String formatLoadingStage(SettingsUiStrings strings, String sourceName) {
        if (sourceName == null) return "";
        String clean = sourceName.trim();
        if (clean.isEmpty()) return "";
        if (strings == null) return "Checking " + clean + "…";
        return strings.format("lyrics_loading_checking_source", "Checking %1$s…", clean);
    }

    private void applyStageToView() {
        TextView stage = activeStageView;
        if (stage == null || !stageRevealEligible || pendingStageLabel.isEmpty()) return;
        stage.setText(pendingStageLabel);
        if (stage.getVisibility() != View.VISIBLE) {
            stage.setVisibility(View.VISIBLE);
            if (!Motion.animationsEnabled()) {
                stage.setAlpha(1f);
            } else {
                stage.animate().alpha(1f).setDuration(Motion.dur(Motion.REVEAL))
                        .setInterpolator(Motion.decel()).start();
            }
        }
    }

    private void clearLoadingStageViews() {
        if (activeStageView != null && revealStageRunnable != null) {
            activeStageView.removeCallbacks(revealStageRunnable);
            activeStageView.animate().cancel();
        }
        activeStageView = null;
        activeLoadingTextView = null;
        revealStageRunnable = null;
        pendingStageLabel = "";
        stageRevealEligible = false;
    }

    private void alignLoadingStart(
            ScrollView lyricsScroll,
            LinearLayout lyricsColumn,
            View loadingView,
            float anchorFraction
    ) {
        Runnable align = () -> {
            if (loadingView.getParent() != lyricsColumn) return;
            ViewGroup.LayoutParams rawParams = loadingView.getLayoutParams();
            if (!(rawParams instanceof LinearLayout.LayoutParams)) return;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rawParams;
            int topMargin = loadingTopMargin(
                    lyricsScroll.getHeight(), lyricsScroll.getPaddingTop(), anchorFraction);
            if (params.topMargin != topMargin) {
                params.topMargin = topMargin;
                loadingView.setLayoutParams(params);
            }
            // A song change can leave the prior document's scroll offset in place. Reset both now
            // and after layout, when ScrollView has recalculated the shorter loading content range.
            lyricsScroll.scrollTo(0, 0);
        };
        align.run();
        lyricsScroll.post(align);
    }

    static int loadingTopMargin(int viewportHeightPx, int paddingTopPx) {
        return loadingTopMargin(viewportHeightPx, paddingTopPx, 0.5f);
    }

    /** Top margin that starts the loading placeholder at the focus position. */
    static int loadingTopMargin(int viewportHeightPx, int paddingTopPx, float anchorFraction) {
        if (viewportHeightPx <= 0) return 0;
        float fraction = Float.isNaN(anchorFraction) ? 0.5f
                : Math.max(0f, Math.min(1f, anchorFraction));
        return Math.max(0, Math.round(viewportHeightPx * fraction) - Math.max(0, paddingTopPx));
    }

    /** Shows the instrumental label only when the track has instrumental evidence. */
    void showInstrumental(LinearLayout lyricsColumn) {
        SettingsUiStrings strings = UiLanguage.strings(activity,
                config.get(Settings.UI_LANGUAGE));
        showMusicNote(lyricsColumn, strings.get("lyrics_instrumental", "Instrumental"));
    }

    private void showMusicNote(LinearLayout lyricsColumn, String label) {
        clearLoadingStageViews();
        lyricsColumn.removeAllViews();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView note = textFactory.createText(activity, "♫", 56, Color.WHITE,
                textFactory.resolveTypeface(true));
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(16), dp(72), dp(16), dp(4));
        box.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (label != null) {
            TextView title = textFactory.createText(activity, label, 22, Color.WHITE,
                    textFactory.resolveTypeface(true));
            title.setGravity(Gravity.CENTER);
            title.setAlpha(0.85f);
            box.addView(title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        lyricsColumn.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // A slow breath on the note, so the screen reads as music playing rather than an error.
        ValueAnimator breathe = ValueAnimator.ofFloat(0.55f, 1f);
        breathe.setDuration(1600);
        breathe.setRepeatCount(ValueAnimator.INFINITE);
        breathe.setRepeatMode(ValueAnimator.REVERSE);
        breathe.setInterpolator(new AccelerateDecelerateInterpolator());
        breathe.addUpdateListener(a -> note.setAlpha((float) a.getAnimatedValue()));
        note.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                breathe.start();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                breathe.cancel();
            }
        });
        if (note.isAttachedToWindow()) breathe.start();
    }

    /** Keeps fetch failures in diagnostics and shows a music note without a track classification. */
    void showError(LinearLayout lyricsColumn, String error) {
        LyricsErrorSentences.Report report = LyricsErrorSentences.describe(error);
        XpLog.log("[SpotifyPlusDiagnostics] lyrics_fetch error_surface verdict="
                + report.verdict.token() + " chain=" + safe(error));
        Diagnostics.event("lyrics_fetch", "error_surface",
                Diagnostics.context("result", report.verdict.token(),
                        "reason", LyricsErrorSentences.diagnosticToken(error)));

        showMusicNote(lyricsColumn, null);
    }
}
