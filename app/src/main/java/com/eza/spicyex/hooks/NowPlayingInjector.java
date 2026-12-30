package com.eza.spicyex.hooks;

import static com.eza.spicyex.hooks.NativeLyricsUtils.dp;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.lyrics.render.ArtworkLyricsOverlayView;
import com.eza.spicyex.lyrics.render.LiveLyricCardView;
import com.eza.spicyex.lyrics.render.NowPlayingTheaterView;
import com.eza.spicyex.ui.Motion;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

import com.eza.spicyex.xposed.platform.XpLog;

/** Owns injection and lifecycle for the now-playing live lyric card. */
final class NowPlayingInjector {
    private static final int TAG_LIVE_CARD = 0x53504C43; // SPLC
    private static final int TAG_ARTWORK_OVERLAY = 0x53504C41; // SPLA
    private static final int TAG_THEATER_OVERLAY = 0x53504C54; // SPLT

    private final NativeSpicyLyricsHook hook;
    private final WeakHashMap<Activity, NowPlayingLyricController> controllers = new WeakHashMap<>();
    private final WeakHashMap<Activity, RetryState> retries = new WeakHashMap<>();
    private final WeakHashMap<Activity, AlignmentRetry> alignments = new WeakHashMap<>();
    private final WeakHashMap<Activity, CachedArtworkTarget> artworkTargets = new WeakHashMap<>();
    private final WeakHashMap<Activity, TheaterHostBinding> theaterBindings = new WeakHashMap<>();
    private static final long[] RETRY_DELAYS_MS = {700L, 1100L, 1700L};
    private static final long[] NOW_PLAYING_RETRY_DELAYS_MS = {
            0L, 16L, 48L, 110L, 220L, 450L, 900L, 1500L
    };
    private static final long[] ALIGNMENT_DELAYS_MS = {500L, 700L, 1400L};
    private static final long[] NOW_PLAYING_ALIGNMENT_DELAYS_MS = {0L, 50L, 150L, 400L, 900L};

    static boolean isNowPlayingActivityName(String className) {
        return className != null && className.contains("NowPlaying");
    }

    static long[] retryDelaysForActivity(String className) {
        return isNowPlayingActivityName(className) ? NOW_PLAYING_RETRY_DELAYS_MS : RETRY_DELAYS_MS;
    }

    static long[] alignmentDelaysForActivity(String className) {
        return isNowPlayingActivityName(className)
                ? NOW_PLAYING_ALIGNMENT_DELAYS_MS : ALIGNMENT_DELAYS_MS;
    }

    NowPlayingInjector(NativeSpicyLyricsHook hook) {
        this.hook = hook;
    }

    void schedule(Activity activity) {
        if (activity == null) return;
        try {
            if (!hook.isNativeSpicyEnabled(activity)) return;
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor == null) return;
            cancelRetry(activity);
            RetryState state = new RetryState(activity, decor);
            synchronized (retries) {
                retries.put(activity, state);
            }
            state.postNext();
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " schedule live card injection failed: " + t);
        }
    }

    void stop(Activity activity) {
        if (activity == null) return;
        cancelRetry(activity);
        cancelAlignment(activity);
        NowPlayingLyricController controller;
        synchronized (controllers) {
            controller = controllers.get(activity);
        }
        if (controller != null) controller.stop();
    }

    void destroy(Activity activity) {
        stop(activity);
        synchronized (controllers) {
            controllers.remove(activity);
        }
        detachArtworkTarget(activity);
        detachTheaterBinding(activity);
    }

    private void detachTheaterBinding(Activity activity) {
        TheaterHostBinding binding;
        synchronized (theaterBindings) {
            binding = theaterBindings.remove(activity);
        }
        if (binding != null) binding.detach();
    }

    private void detachArtworkTarget(Activity activity) {
        CachedArtworkTarget cached;
        synchronized (artworkTargets) {
            cached = artworkTargets.remove(activity);
        }
        if (cached != null) cached.detach();
    }

    private void detachArtworkTargetIfSame(Activity activity, CachedArtworkTarget expected) {
        boolean removed = removeSlotIfSame(artworkTargets, activity, expected);
        if (removed && expected != null) expected.detach();
    }

    static <K, V> V replaceSlot(java.util.Map<K, V> map, K key, V replacement,
                                java.util.function.Consumer<V> cleanup) {
        V previous;
        synchronized (map) {
            previous = map.put(key, replacement);
        }
        if (previous != null && previous != replacement && cleanup != null) {
            cleanup.accept(previous);
        }
        return previous;
    }

    static <K, V> boolean removeSlotIfSame(java.util.Map<K, V> map, K key, V expected) {
        synchronized (map) {
            if (map.get(key) != expected) return false;
            map.remove(key);
            return true;
        }
    }

    interface ObserverRemoval {
        boolean isAlive();
        void removeListeners();
    }

    static void detachObservers(ObserverRemoval saved, ObserverRemoval fallback) {
        if (saved != null && saved.isAlive()) {
            saved.removeListeners();
        }
        if (fallback != null && !fallback.equals(saved) && fallback.isAlive()) {
            fallback.removeListeners();
        }
    }

    boolean consumeArtworkBack(Activity activity) {
        NowPlayingLyricController controller;
        synchronized (controllers) {
            controller = controllers.get(activity);
        }
        return controller != null && controller.consumeArtworkBack();
    }

    private boolean inject(Activity activity) {
        try {
            if (activity == null || !hook.isNativeSpicyEnabled(activity)) return true;
            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) return false;
            if (content.findViewWithTag(TAG_LIVE_CARD) != null) {
                NowPlayingLyricController controller;
                synchronized (controllers) {
                    controller = controllers.get(activity);
                }
                if (controller != null) controller.start();
                return true;
            }
            View lyricsElement = SpotifyViewTree.firstNamed(content, "lyrics_element");
            if (lyricsElement == null || !(lyricsElement.getParent() instanceof ViewGroup)) return false;
            ViewGroup parent = (ViewGroup) lyricsElement.getParent();
            if (parent.findViewWithTag(TAG_LIVE_CARD) != null) return true;

            int index = parent.indexOfChild(lyricsElement);
            ViewGroup.LayoutParams layoutParams = lyricsElement.getLayoutParams();
            LiveLyricCardView card = new LiveLyricCardView(activity);
            card.setTag(TAG_LIVE_CARD);
            parent.removeView(lyricsElement);
            card.setLayoutParams(layoutParams);
            parent.addView(card, index);

            // Remove any prior overlay and detach any prior artwork target before re-injecting
            // into a long-lived MainActivity whose Now Playing view subtree was recreated.
            View staleOverlay;
            while ((staleOverlay = content.findViewWithTag(TAG_ARTWORK_OVERLAY)) != null) {
                if (!(staleOverlay.getParent() instanceof ViewGroup)) break;
                ((ViewGroup) staleOverlay.getParent()).removeView(staleOverlay);
            }
            View staleTheater;
            while ((staleTheater = content.findViewWithTag(TAG_THEATER_OVERLAY)) != null) {
                if (!(staleTheater.getParent() instanceof ViewGroup)) break;
                ((ViewGroup) staleTheater.getParent()).removeView(staleTheater);
            }
            detachArtworkTarget(activity);
            detachTheaterBinding(activity);

            ArtworkLyricsOverlayView artworkOverlay = new ArtworkLyricsOverlayView(activity);
            artworkOverlay.setTag(TAG_ARTWORK_OVERLAY);
            content.addView(artworkOverlay, new FrameLayout.LayoutParams(1, 1));

            TheaterHostBinding theaterBinding = mountTheaterHost(activity, content);
            NowPlayingTheaterView theaterView = theaterBinding == null ? null : theaterBinding.theaterView;
            if (theaterBinding != null) {
                replaceSlot(theaterBindings, activity, theaterBinding, TheaterHostBinding::detach);
            }

            NowPlayingLyricController controller = new NowPlayingLyricController(
                    hook, activity, card, artworkOverlay, theaterView,
                    new NowPlayingLyricController.ArtworkTargetHost() {
                private NowPlayingLyricController.TargetInvalidationListener invalidationListener;
                private NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener;

                @Override
                public NowPlayingArtworkTargetResolver.Resolution resolve(boolean applyBounds) {
                    return resolveArtworkTarget(
                            activity, artworkOverlay, applyBounds, invalidationListener,
                            theaterInvalidationListener);
                }

                @Override
                public NowPlayingArtworkTargetResolver.TheaterResolution resolveTheaterMedia() {
                    return resolveTheaterMediaTarget(
                            activity, theaterBinding, invalidationListener,
                            theaterInvalidationListener);
                }

                @Override
                public NowPlayingLyricController.TheaterGeometry theaterGeometry() {
                    return theaterBinding == null
                            ? NowPlayingLyricController.TheaterGeometry.UNAVAILABLE
                            : theaterBinding.currentGeometry();
                }

                @Override
                public void setTheaterCoverHidden(boolean hidden) {
                    if (theaterBinding != null) theaterBinding.setCoverHidden(hidden, false);
                }

                @Override
                public void setTheaterVideoLayoutConverted(boolean converted, boolean restoreSmallArtHidden,
                                                           boolean animate) {
                    if (theaterBinding != null) {
                        theaterBinding.setVideoLayoutConverted(converted, restoreSmallArtHidden, animate);
                    }
                }

                @Override
                public void setTheaterSmallArtFallback(Bitmap bitmap) {
                    if (theaterBinding != null) theaterBinding.setSmallArtFallback(bitmap);
                }

                @Override
                public void setTheaterFullBleedClipEnabled(boolean enabled) {
                    if (theaterBinding != null) theaterBinding.setFullBleedClipEnabled(enabled);
                }

                @Override
                public void invalidate() {
                    invalidateArtworkTarget(activity);
                }

                @Override
                public void setInvalidationListener(
                        NowPlayingLyricController.TargetInvalidationListener listener
                ) {
                    invalidationListener = listener;
                }

                @Override
                public void setTheaterInvalidationListener(
                        NowPlayingLyricController.TheaterInvalidationListener listener
                ) {
                    theaterInvalidationListener = listener;
                    if (theaterBinding != null) theaterBinding.setGeometryListener(listener);
                }
            });
            replaceSlot(controllers, activity, controller, NowPlayingLyricController::stop);
            controller.start();

            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor != null) {
                cancelAlignment(activity);
                AlignmentRetry alignment = new AlignmentRetry(activity, decor, card);
                synchronized (alignments) {
                    alignments.put(activity, alignment);
                }
                alignment.postNext();
            }
            XpLog.log(NativeSpicyLyricsHook.TAG + " live lyric card injected in " + activity.getClass().getName());
            Diagnostics.event("renderer", "mount_state",
                    Diagnostics.context("surface", "now_playing", "mounted", "true"));
            return true;
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " live card inject failed: " + t);
            Diagnostics.event("renderer", "mount_state", t,
                    Diagnostics.context("surface", "now_playing", "mounted", "false"));
            return false;
        }
    }

    private TheaterHostBinding mountTheaterHost(Activity activity, FrameLayout content) {
        try {
            View rawOverlay = SpotifyViewTree.firstNamed(content, "revised_template_overlay");
            if (!(rawOverlay instanceof ViewGroup)) return null;
            ViewGroup overlay = (ViewGroup) rawOverlay;
            View header = SpotifyViewTree.firstNamed(overlay, "player_overlay_header");
            View footer = SpotifyViewTree.firstNamed(overlay, "player_overlay_footer");
            if (header == null || footer == null
                    || header.getParent() != overlay || footer.getParent() != overlay) {
                return null;
            }
            NowPlayingTheaterView theaterView = new NowPlayingTheaterView(activity);
            theaterView.setTag(TAG_THEATER_OVERLAY);
            // Index 0 inside revised_template_overlay keeps Spotify's header and footer on top in
            // Z-order, preserves OverlayHidingFrameLayout.h, and scrolls natively inside PeekScrollView.
            overlay.addView(theaterView, 0, new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new TheaterHostBinding(activity, overlay, header, footer, theaterView);
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " mount theater host failed: " + t);
            return null;
        }
    }

    private NowPlayingArtworkTargetResolver.Resolution resolveArtworkTarget(
            Activity activity,
            ArtworkLyricsOverlayView overlay,
            boolean applyBounds,
            NowPlayingLyricController.TargetInvalidationListener invalidationListener,
            NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener
    ) {
        try {
            FrameLayout content = activity == null ? null : activity.findViewById(android.R.id.content);
            if (content == null) return new NowPlayingArtworkTargetResolver.Resolution(
                    NowPlayingArtworkTargetResolver.Kind.NONE, null);
            CachedArtworkTarget cached = ensureCachedTarget(
                    activity, content, invalidationListener, theaterInvalidationListener);
            if (cached == null) return new NowPlayingArtworkTargetResolver.Resolution(
                    NowPlayingArtworkTargetResolver.Kind.NONE, null);
            NowPlayingArtworkTargetResolver.Resolution resolution = cached.currentResolution();
            if (applyBounds) applyArtworkBounds(content, overlay, resolution);
            return resolution;
        } catch (Throwable ignored) {
            return new NowPlayingArtworkTargetResolver.Resolution(
                    NowPlayingArtworkTargetResolver.Kind.AMBIGUOUS, null);
        }
    }

    private NowPlayingArtworkTargetResolver.TheaterResolution resolveTheaterMediaTarget(
            Activity activity,
            TheaterHostBinding theaterBinding,
            NowPlayingLyricController.TargetInvalidationListener invalidationListener,
            NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener
    ) {
        try {
            FrameLayout content = activity == null ? null : activity.findViewById(android.R.id.content);
            if (content == null || theaterBinding == null) {
                return new NowPlayingArtworkTargetResolver.TheaterResolution(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
            }
            ViewGroup overlay = theaterBinding.overlay.get();
            if (overlay == null || !overlay.isAttachedToWindow()) {
                return new NowPlayingArtworkTargetResolver.TheaterResolution(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
            }
            CachedArtworkTarget cached = ensureCachedTarget(
                    activity, content, invalidationListener, theaterInvalidationListener);
            if (cached == null) {
                return new NowPlayingArtworkTargetResolver.TheaterResolution(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
            }
            return cached.currentTheaterResolution(overlay, theaterBinding);
        } catch (Throwable ignored) {
            return new NowPlayingArtworkTargetResolver.TheaterResolution(
                    NowPlayingArtworkTargetResolver.TheaterMediaKind.AMBIGUOUS, null);
        }
    }

    private CachedArtworkTarget ensureCachedTarget(
            Activity activity,
            FrameLayout content,
            NowPlayingLyricController.TargetInvalidationListener invalidationListener,
            NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener
    ) {
        CachedArtworkTarget cached;
        synchronized (artworkTargets) {
            cached = artworkTargets.get(activity);
        }
        if (cached != null) {
            if (cached.isValid(content)) {
                return cached;
            }
            detachArtworkTargetIfSame(activity, cached);
        }
        View mediaRoot = findCenteredMusicContainer(content);
        if (mediaRoot == null) return null;
        List<DetectedCandidate> detected = new ArrayList<>();
        List<View> potentialVideos = new ArrayList<>();
        List<View> potentialCovers = new ArrayList<>();
        List<ViewGroup> observedGroups = new ArrayList<>();
        collectArtworkCandidates(mediaRoot, detected, potentialVideos, potentialCovers, observedGroups);
        List<NowPlayingArtworkTargetResolver.Candidate> candidates = new ArrayList<>();
        for (DetectedCandidate candidate : detected) candidates.add(candidate.candidate);
        NowPlayingArtworkTargetResolver.Resolution resolution =
                NowPlayingArtworkTargetResolver.resolve(candidates);
        View targetView = null;
        for (DetectedCandidate candidate : detected) {
            if (resolution.kind == NowPlayingArtworkTargetResolver.Kind.CANVAS && candidate.candidate.video) {
                targetView = candidate.view;
                break;
            }
            if (resolution.kind == NowPlayingArtworkTargetResolver.Kind.COVER
                    && sameBounds(candidate.candidate, resolution.cover)) {
                targetView = candidate.view;
                break;
            }
        }
        CachedArtworkTarget next = new CachedArtworkTarget(
                mediaRoot, targetView, potentialVideos, potentialCovers, observedGroups,
                resolution.kind, invalidationListener, theaterInvalidationListener);
        synchronized (artworkTargets) {
            CachedArtworkTarget previous = artworkTargets.put(activity, next);
            if (previous != null) previous.detach();
        }
        return next;
    }

    private void invalidateArtworkTarget(Activity activity) {
        synchronized (artworkTargets) {
            CachedArtworkTarget cached = artworkTargets.get(activity);
            if (cached != null) cached.invalidated = true;
        }
    }

    private void applyArtworkBounds(
            FrameLayout content,
            ArtworkLyricsOverlayView overlay,
            NowPlayingArtworkTargetResolver.Resolution resolution
    ) {
        if (resolution == null || resolution.kind != NowPlayingArtworkTargetResolver.Kind.COVER
                || resolution.cover == null) return;
        int[] contentLocation = new int[2];
        content.getLocationInWindow(contentLocation);
        FrameLayout.LayoutParams lp = overlay.getLayoutParams() instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) overlay.getLayoutParams()
                : new FrameLayout.LayoutParams(1, 1);
        lp.width = resolution.cover.right - resolution.cover.left;
        lp.height = resolution.cover.bottom - resolution.cover.top;
        lp.leftMargin = resolution.cover.left - contentLocation[0];
        lp.topMargin = resolution.cover.top - contentLocation[1];
        overlay.setLayoutParams(lp);
        overlay.bringToFront();
    }

    private View findCenteredMusicContainer(FrameLayout content) {
        View carousel = findVisibleTrackCarousel(content);
        if (carousel == null) return null;
        List<View> roots = SpotifyViewTree.allNamed(carousel, "music_container");
        Rect contentRect = new Rect();
        if (!carousel.getGlobalVisibleRect(contentRect)) return null;
        float centerX = contentRect.exactCenterX();
        float centerY = contentRect.exactCenterY();
        View best = null;
        double bestDistance = Double.MAX_VALUE;
        for (View root : roots) {
            Rect visible = new Rect();
            if (root == null || root.getVisibility() != View.VISIBLE || root.getAlpha() <= 0.01f
                    || !root.getGlobalVisibleRect(visible) || root.getWidth() <= 0 || root.getHeight() <= 0
                    || visible.width() < root.getWidth() * 0.80f
                    || visible.height() <= 0) continue;
            double dx = visible.exactCenterX() - centerX;
            double dy = visible.exactCenterY() - centerY;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                best = root;
                bestDistance = distance;
            }
        }
        return best;
    }

    private View findVisibleTrackCarousel(FrameLayout content) {
        List<View> carousels = SpotifyViewTree.allNamed(content, "track_carousel");
        View best = null;
        int bestArea = 0;
        for (View carousel : carousels) {
            Rect visible = new Rect();
            if (carousel == null || carousel.getVisibility() != View.VISIBLE
                    || carousel.getAlpha() <= 0.01f || !carousel.getGlobalVisibleRect(visible)) continue;
            int area = visible.width() * visible.height();
            if (area > bestArea) {
                best = carousel;
                bestArea = area;
            }
        }
        return best;
    }

    private void collectArtworkCandidates(
            View root,
            List<DetectedCandidate> out,
            List<View> potentialVideos,
            List<View> potentialCovers,
            List<ViewGroup> observedGroups
    ) {
        if (root == null || out == null) return;
        SpotifyViewTree.forEach(root, view -> {
            String entry = SpotifyViewTree.resourceEntryName(view);
            boolean video = isVideo(view, entry);
            if (video) potentialVideos.add(view);
            boolean namedCover = view instanceof ImageView && isNamedCover(entry);
            if (namedCover) potentialCovers.add(view);
            Rect visible = new Rect();
            if (view.getVisibility() == View.VISIBLE && view.getAlpha() > 0.01f
                    && view.getGlobalVisibleRect(visible) && visible.width() > 0 && visible.height() > 0) {
                if (video && view.getWidth() >= dp(80) && view.getHeight() >= dp(80)) {
                    out.add(new DetectedCandidate(view, new NowPlayingArtworkTargetResolver.Candidate(
                            true, visible.left, visible.top, visible.right, visible.bottom)));
                } else if (view instanceof ImageView && isPlausibleCover(view, entry, visible)) {
                    out.add(new DetectedCandidate(view, new NowPlayingArtworkTargetResolver.Candidate(
                            false, visible.left, visible.top, visible.right, visible.bottom)));
                }
            }
            if (view instanceof ViewGroup) observedGroups.add((ViewGroup) view);
        });
    }

    private boolean sameBounds(
            NowPlayingArtworkTargetResolver.Candidate left,
            NowPlayingArtworkTargetResolver.Candidate right
    ) {
        return left != null && right != null && left.left == right.left && left.top == right.top
                && left.right == right.right && left.bottom == right.bottom;
    }

    private static final class DetectedCandidate {
        final View view;
        final NowPlayingArtworkTargetResolver.Candidate candidate;

        DetectedCandidate(View view, NowPlayingArtworkTargetResolver.Candidate candidate) {
            this.view = view;
            this.candidate = candidate;
        }
    }

    private final class TheaterHostBinding implements View.OnLayoutChangeListener,
            View.OnAttachStateChangeListener {
        final WeakReference<ViewGroup> overlay;
        final WeakReference<View> header;
        final WeakReference<View> footer;
        final NowPlayingTheaterView theaterView;
        private final WeakReference<Window> windowRef;
        private TheaterWindowCallback windowCallback;
        private final boolean originalOverlayClipToPadding;
        private final boolean originalOverlayClipChildren;
        private NowPlayingLyricController.TheaterInvalidationListener listener;
        private View coverContainer;
        private ImageView coverImageView;
        private float previousCoverAlpha = -1f;
        private WeakReference<ViewGroup> trackInfoContainerRef = new WeakReference<>(null);
        private WeakReference<ImageView> footerSmallArtRef = new WeakReference<>(null);
        private boolean smallArtOutlineApplied;
        private ViewTreeObserver smallArtPreDrawObserver;
        private int smallArtPreDrawReentry;
        private final TheaterConversionState<Drawable, Bitmap> conversion =
                new TheaterConversionState<>(new ConversionHost<Drawable, Bitmap>() {
                    @Override public boolean hasCover() {
                        return coverContainer != null;
                    }

                    @Override public void applyCoverHidden(boolean hidden, boolean animate) {
                        applyCoverHiddenToView(hidden, animate);
                    }

                    @Override public boolean hasSmallArt() {
                        return resolveFooterSmallArt() != null;
                    }

                    @Override public boolean isSmallArtVisible() {
                        ImageView smallArt = resolveFooterSmallArt();
                        return smallArt != null && smallArt.getVisibility() == View.VISIBLE;
                    }

                    @Override public void setSmallArtVisible(boolean visible, boolean animate) {
                        ImageView smallArt = resolveFooterSmallArt();
                        if (smallArt == null) return;
                        ViewGroup container = trackInfoContainerRef.get();
                        if (visible) {
                            if (animate && container != null && container.isLaidOut()
                                    && Motion.animationsEnabled()) {
                                beginFooterLayoutTransition(container, true);
                            } else if (container != null) {
                                TransitionManager.endTransitions(container);
                            }
                            smallArt.setVisibility(View.VISIBLE);
                        } else {
                            if (animate && container != null && container.isLaidOut()
                                    && Motion.animationsEnabled()) {
                                beginFooterLayoutTransition(container, false);
                            } else if (container != null) {
                                TransitionManager.endTransitions(container);
                            }
                            smallArt.setVisibility(View.GONE);
                        }
                    }

                    @Override public void attachSmallArtPreDrawGuard() {
                        TheaterHostBinding.this.attachSmallArtPreDrawGuard();
                    }

                    @Override public void detachSmallArtPreDrawGuard() {
                        TheaterHostBinding.this.detachSmallArtPreDrawGuard();
                    }

                    @Override public void ensureSmallArtOutline() {
                        ImageView smallArt = resolveFooterSmallArt();
                        if (smallArt == null || smallArtOutlineApplied) return;
                        smallArtOutlineApplied = true;
                        int radiusPx = dp(4);
                        smallArt.setClipToOutline(true);
                        smallArt.setOutlineProvider(new ViewOutlineProvider() {
                            @Override public void getOutline(View view, Outline outline) {
                                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                            }
                        });
                    }

                    @Override public Drawable currentSmallArtDrawable() {
                        ImageView smallArt = resolveFooterSmallArt();
                        return smallArt == null ? null : smallArt.getDrawable();
                    }

                    @Override public Bitmap drawableBitmap(Drawable drawable) {
                        return drawable instanceof BitmapDrawable
                                ? ((BitmapDrawable) drawable).getBitmap() : null;
                    }

                    @Override public boolean isBitmapRecycled(Bitmap bitmap) {
                        return bitmap.isRecycled();
                    }

                    @Override public Bitmap currentCoverBitmap() {
                        if (coverImageView == null) return null;
                        Drawable coverDrawable = coverImageView.getDrawable();
                        return coverDrawable instanceof BitmapDrawable
                                ? ((BitmapDrawable) coverDrawable).getBitmap() : null;
                    }

                    @Override public void clearSmallArtDrawable() {
                        ImageView smallArt = resolveFooterSmallArt();
                        if (smallArt != null) smallArt.setImageDrawable(null);
                    }

                    @Override public void clearSmallArtDrawableIfMatches(Drawable expected) {
                        ImageView smallArt = footerSmallArtRef.get();
                        if (smallArt != null && smallArt.getDrawable() == expected) {
                            smallArt.setImageDrawable(null);
                        }
                    }

                    @Override public Drawable installSmallArtBitmap(Bitmap bitmap) {
                        ImageView smallArt = resolveFooterSmallArt();
                        if (smallArt == null) return null;
                        smallArt.setImageBitmap(bitmap);
                        return smallArt.getDrawable();
                    }

                    @Override public void applyFullBleedClip(boolean enabled) {
                        ViewGroup ov = overlay.get();
                        if (ov == null) return;
                        if (enabled) {
                            ov.setClipToPadding(false);
                            ov.setClipChildren(false);
                        } else {
                            ov.setClipToPadding(originalOverlayClipToPadding);
                            ov.setClipChildren(originalOverlayClipChildren);
                        }
                    }
                });
        private final ViewTreeObserver.OnPreDrawListener smallArtPreDrawListener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (!conversion.isSmallArtForcedVisible()) return true;
                ImageView smallArt = resolveFooterSmallArt();
                if (smallArt == null) return true;
                conversion.ensureSmallArtDrawable(null);
                if (smallArt.getVisibility() != View.VISIBLE) {
                    // Spotify's native vh7/ig binder hides smallArtView on COVER track emissions.
                    // Restore VISIBLE synchronously before the frame paints so there is zero flicker.
                    smallArt.setVisibility(View.VISIBLE);
                    if (smallArtPreDrawReentry < 2) {
                        smallArtPreDrawReentry++;
                        return false;
                    }
                }
                smallArtPreDrawReentry = 0;
                return true;
            }
        };
        private int lastOverlayHeight = -1;
        private int lastTopInset = -1;
        private int lastBottomInset = -1;
        private int lastBleedTop = -1;
        private int lastBleedBottom = -1;

        TheaterHostBinding(Activity activity, ViewGroup overlay, View header, View footer,
                           NowPlayingTheaterView theaterView) {
            this.overlay = new WeakReference<>(overlay);
            this.header = new WeakReference<>(header);
            this.footer = new WeakReference<>(footer);
            this.theaterView = theaterView;
            Window window = activity == null ? null : activity.getWindow();
            Window.Callback existing = window == null ? null : window.getCallback();
            if (window != null && existing != null) {
                this.windowRef = new WeakReference<>(window);
                this.windowCallback = new TheaterWindowCallback(existing, theaterView);
                window.setCallback(this.windowCallback);
            } else {
                this.windowRef = new WeakReference<>(null);
                this.windowCallback = null;
            }
            this.originalOverlayClipToPadding = overlay.getClipToPadding();
            this.originalOverlayClipChildren = overlay.getClipChildren();
            theaterView.addOnAttachStateChangeListener(this);
            overlay.addOnLayoutChangeListener(this);
            header.addOnLayoutChangeListener(this);
            footer.addOnLayoutChangeListener(this);
        }

        // revised_template_overlay uses fitsSystemWindows=true (paddingTop=statusBarHeight).
        // Disable clipping only while a full-bleed theater surface is actually active, and
        // restore Spotify's original flags whenever theater is hidden, disabled, or in 1-line mode.
        void setFullBleedClipEnabled(boolean enabled) {
            conversion.setFullBleedClipEnabled(enabled);
        }

        void bindCover(View container, ImageView imageView) {
            if (coverContainer == container && coverImageView == imageView) return;
            if (coverContainer != null) {
                restoreCoverImmediately(coverContainer);
                coverContainer.removeOnAttachStateChangeListener(this);
            }
            coverContainer = container;
            coverImageView = imageView;
            previousCoverAlpha = -1f;
            if (container != null) {
                container.addOnAttachStateChangeListener(this);
            }
            conversion.onCoverChanged(container != null);
        }

        private void restoreCoverImmediately(View container) {
            if (container == null) return;
            container.animate().cancel();
            if (previousCoverAlpha >= 0f) {
                container.setAlpha(previousCoverAlpha);
            } else if (container.getAlpha() < 0.99f) {
                container.setAlpha(1f);
            }
            container.setScaleX(1f);
            container.setScaleY(1f);
        }

        // The carousel owns the square, independently of the player header and footer. Leave its
        // layout, gestures and image visibility intact so host measurement and media probes agree.
        void setCoverHidden(boolean hidden, boolean animate) {
            conversion.setCoverHidden(hidden, animate);
        }

        private void applyCoverHiddenToView(boolean hidden, boolean animate) {
            View target = coverContainer;
            if (target == null) return;
            if (hidden) {
                if (previousCoverAlpha < 0f) {
                    float currentAlpha = target.getAlpha();
                    previousCoverAlpha = currentAlpha > 0.01f ? currentAlpha : 1f;
                }
                if (animate && Motion.animationsEnabled() && target.isAttachedToWindow()) {
                    target.animate().cancel();
                    if (target.getWidth() > 0 && target.getHeight() > 0) {
                        target.setPivotX(target.getWidth() * 0.5f);
                        target.setPivotY(target.getHeight() * 0.5f);
                    }
                    target.animate()
                            .alpha(0f)
                            .scaleX(0.92f)
                            .scaleY(0.92f)
                            .setDuration(Motion.dur(520))
                            .setInterpolator(new PathInterpolator(0.20f, 0f, 0f, 1f))
                            .withLayer()
                            .start();
                } else {
                    target.animate().cancel();
                    target.setAlpha(0f);
                    target.setScaleX(1f);
                    target.setScaleY(1f);
                }
            } else {
                float restoreAlpha = previousCoverAlpha >= 0f ? previousCoverAlpha : 1f;
                if (animate && Motion.animationsEnabled() && target.isAttachedToWindow()) {
                    target.animate().cancel();
                    if (target.getWidth() > 0 && target.getHeight() > 0) {
                        target.setPivotX(target.getWidth() * 0.5f);
                        target.setPivotY(target.getHeight() * 0.5f);
                    }
                    target.animate()
                            .alpha(restoreAlpha)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(Motion.dur(520))
                            .setInterpolator(new PathInterpolator(0.20f, 0f, 0f, 1f))
                            .withLayer()
                            .start();
                } else {
                    target.animate().cancel();
                    target.setAlpha(restoreAlpha);
                    target.setScaleX(1f);
                    target.setScaleY(1f);
                }
                previousCoverAlpha = -1f;
            }
        }

        /**
         * Converts Spotify's stock album-art Now Playing layout into Spotify's stock video-bg
         * layout (big cover hidden, native small album art visible to the left of song title and
         * artist inside {@code track_info_feedback_container}) and back with seamless animation.
         */
        void setVideoLayoutConverted(boolean converted, boolean restoreSmallArtHidden, boolean animate) {
            conversion.setVideoLayoutConverted(converted, restoreSmallArtHidden, animate);
        }

        void setSmallArtFallback(Bitmap bitmap) {
            conversion.setSmallArtFallback(bitmap);
        }

        private void beginFooterLayoutTransition(ViewGroup container, boolean showingSmallArt) {
            TransitionManager.endTransitions(container);
            PathInterpolator smooth = new PathInterpolator(0.20f, 0f, 0f, 1f);
            TransitionSet set = new TransitionSet();
            set.setOrdering(TransitionSet.ORDERING_TOGETHER);
            ChangeBounds bounds = new ChangeBounds();
            bounds.setInterpolator(smooth);
            if (showingSmallArt) {
                // Slide title/artist right first, then fade small cover art into the cleared slot
                // so the thumbnail never paints over the sliding track title.
                bounds.setStartDelay(0L);
                bounds.setDuration(Motion.dur(400));
                Fade fadeIn = new Fade(Fade.IN);
                fadeIn.setStartDelay(Motion.dur(240));
                fadeIn.setDuration(Motion.dur(280));
                fadeIn.setInterpolator(smooth);
                set.addTransition(bounds);
                set.addTransition(fadeIn);
            } else {
                // Fade small cover art out completely before sliding title/artist back left.
                Fade fadeOut = new Fade(Fade.OUT);
                fadeOut.setStartDelay(0L);
                fadeOut.setDuration(Motion.dur(140));
                fadeOut.setInterpolator(new PathInterpolator(0.40f, 0f, 1f, 1f));
                bounds.setStartDelay(Motion.dur(160));
                bounds.setDuration(Motion.dur(360));
                set.addTransition(fadeOut);
                set.addTransition(bounds);
            }
            TransitionManager.beginDelayedTransition(container, set);
        }

        private ImageView resolveFooterSmallArt() {
            ImageView cached = footerSmallArtRef.get();
            ViewGroup cachedContainer = trackInfoContainerRef.get();
            if (cached != null && cachedContainer != null
                    && cached.getParent() == cachedContainer && cached.isAttachedToWindow()) {
                return cached;
            }
            View ftr = footer.get();
            if (ftr == null) return null;
            View rawContainer = SpotifyViewTree.firstNamed(ftr, "track_info_feedback_container");
            if (!(rawContainer instanceof ViewGroup)) return null;
            ViewGroup container = (ViewGroup) rawContainer;
            View trackInfoView = null;
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                if (child != null && SpotifyViewTree.firstNamed(child, "track_info_view_title") != null) {
                    trackInfoView = child;
                    break;
                }
            }
            if (trackInfoView == null) return null;
            ImageView found = findSmallArtChild(container, trackInfoView, dp(32), dp(72));
            if (found != null) {
                if (found != cached) smallArtOutlineApplied = false;
                trackInfoContainerRef = new WeakReference<>(container);
                footerSmallArtRef = new WeakReference<>(found);
            }
            return found;
        }

        private void attachSmallArtPreDrawGuard() {
            if (smallArtPreDrawObserver != null && smallArtPreDrawObserver.isAlive()) return;
            View anchor = trackInfoContainerRef.get();
            if (anchor == null) anchor = footer.get();
            if (anchor == null) return;
            smallArtPreDrawObserver = anchor.getViewTreeObserver();
            if (smallArtPreDrawObserver != null && smallArtPreDrawObserver.isAlive()) {
                smallArtPreDrawObserver.addOnPreDrawListener(smallArtPreDrawListener);
            }
        }

        private void detachSmallArtPreDrawGuard() {
            smallArtPreDrawReentry = 0;
            ViewTreeObserver saved = smallArtPreDrawObserver;
            smallArtPreDrawObserver = null;
            if (saved != null && saved.isAlive()) {
                saved.removeOnPreDrawListener(smallArtPreDrawListener);
            }
            View anchor = trackInfoContainerRef.get();
            if (anchor == null) anchor = footer.get();
            ViewTreeObserver current = anchor == null ? null : anchor.getViewTreeObserver();
            if (current != null && current != saved && current.isAlive()) {
                current.removeOnPreDrawListener(smallArtPreDrawListener);
            }
        }

        @Override public void onViewDetachedFromWindow(View view) {
            if (view == coverContainer) {
                bindCover(null, null);
                if (listener != null) listener.onTheaterMediaInvalidated(false);
                return;
            }
            if (view == theaterView) {
                conversion.onTheaterDetached();
                bindCover(null, null);
                if (listener != null) listener.onTheaterMediaInvalidated(false);
            }
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (listener != null) listener.onTheaterGeometryChanged();
        }

        void setGeometryListener(NowPlayingLyricController.TheaterInvalidationListener listener) {
            this.listener = listener;
        }

        NowPlayingLyricController.TheaterGeometry currentGeometry() {
            ViewGroup ov = overlay.get();
            View hdr = header.get();
            View ftr = footer.get();
            if (ov == null || hdr == null || ftr == null
                    || !ov.isAttachedToWindow() || !theaterView.isAttachedToWindow()
                    || ov.getHeight() <= 0 || hdr.getParent() != ov || ftr.getParent() != ov) {
                return NowPlayingLyricController.TheaterGeometry.UNAVAILABLE;
            }
            int overlayHeight = ov.getHeight();
            int overlayWidth = ov.getWidth();
            int viewTop = theaterView.getHeight() > 0 ? theaterView.getTop() : ov.getPaddingTop();
            int viewBottom = theaterView.getHeight() > 0
                    ? theaterView.getBottom() : (overlayHeight - ov.getPaddingBottom());
            int viewLeft = theaterView.getWidth() > 0 ? theaterView.getLeft() : ov.getPaddingLeft();
            int viewRight = theaterView.getWidth() > 0
                    ? theaterView.getRight() : (overlayWidth - ov.getPaddingRight());
            int theaterHeight = Math.max(0, viewBottom - viewTop);
            int bleedLeft = Math.max(0, viewLeft);
            int bleedTop = Math.max(0, viewTop);
            int bleedRight = Math.max(0, overlayWidth - viewRight);
            int bleedBottom = Math.max(0, overlayHeight - viewBottom);
            int topInset = Math.max(0, hdr.getBottom() - viewTop);
            int footerContentTop = footerVisibleContentTop(ftr);
            int bottomInset = Math.max(0, viewBottom - footerContentTop);
            int safeHeight = Math.max(0, theaterHeight - topInset - bottomInset);
            return new NowPlayingLyricController.TheaterGeometry(
                    true, overlayHeight, theaterHeight, topInset, bottomInset, safeHeight,
                    bleedLeft, bleedTop, bleedRight, bleedBottom);
        }

        /**
         * Returns the top Y (in overlay coordinates) of the topmost visible native control inside
         * {@code player_overlay_footer}, skipping our frozen {@code INVISIBLE} live card so
         * theater lyrics sit flush above Switch-to-video / track title with no empty gap.
         */
        private int footerVisibleContentTop(View footerView) {
            int baseTop = footerView.getTop();
            if (!(footerView instanceof ViewGroup)) return baseTop;
            ViewGroup group = (ViewGroup) footerView;
            int minTop = Integer.MAX_VALUE;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE
                        || child.getHeight() <= 0) continue;
                if (Integer.valueOf(TAG_LIVE_CARD).equals(child.getTag())) continue;
                minTop = Math.min(minTop, child.getTop());
            }
            return minTop == Integer.MAX_VALUE ? baseTop : baseTop + minTop;
        }

        @Override
        public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            NowPlayingLyricController.TheaterGeometry geo = currentGeometry();
            if (!geo.ready) return;
            if (geo.overlayHeight == lastOverlayHeight
                    && geo.topInsetPx == lastTopInset
                    && geo.bottomInsetPx == lastBottomInset
                    && geo.bleedTopPx == lastBleedTop
                    && geo.bleedBottomPx == lastBleedBottom) {
                return;
            }
            lastOverlayHeight = geo.overlayHeight;
            lastTopInset = geo.topInsetPx;
            lastBottomInset = geo.bottomInsetPx;
            lastBleedTop = geo.bleedTopPx;
            lastBleedBottom = geo.bleedBottomPx;
            if (listener != null) listener.onTheaterGeometryChanged();
        }

        void detach() {
            detachWindowCallback();
            conversion.onTheaterDetached();
            bindCover(null, null);
            ViewGroup container = trackInfoContainerRef.get();
            if (container != null) TransitionManager.endTransitions(container);
            theaterView.removeOnAttachStateChangeListener(this);
            ViewGroup ov = overlay.get();
            View hdr = header.get();
            View ftr = footer.get();
            if (ov != null) {
                ov.removeOnLayoutChangeListener(this);
                ov.setClipToPadding(originalOverlayClipToPadding);
                ov.setClipChildren(originalOverlayClipChildren);
            }
            if (hdr != null) hdr.removeOnLayoutChangeListener(this);
            if (ftr != null) ftr.removeOnLayoutChangeListener(this);
            theaterView.hideAndClear();
        }

        private void detachWindowCallback() {
            if (windowCallback == null) return;
            windowCallback.deactivate();
            Window window = windowRef.get();
            if (window != null && window.getCallback() == windowCallback) {
                window.setCallback(windowCallback.delegate);
            }
            windowCallback = null;
        }
    }

    /**
     * Passive {@link Window.Callback} wrapper that observes window touch events strictly after
     * Spotify's native dispatch completes so Canvas double-tap works without altering touch
     * ownership or hooking host views. Turns into a pure pass-through once deactivated.
     */
    private static final class TheaterWindowCallback implements Window.Callback {
        final Window.Callback delegate;
        private final WeakReference<NowPlayingTheaterView> theaterViewRef;
        private volatile boolean active = true;

        TheaterWindowCallback(Window.Callback delegate, NowPlayingTheaterView theaterView) {
            this.delegate = delegate;
            this.theaterViewRef = new WeakReference<>(theaterView);
        }

        void deactivate() {
            active = false;
            theaterViewRef.clear();
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (event == null || !active) {
                return delegate.dispatchTouchEvent(event);
            }
            int action = event.getActionMasked();
            long downTime = event.getDownTime();
            long eventTime = event.getEventTime();
            float x = event.getX();
            float y = event.getY();
            boolean handled = delegate.dispatchTouchEvent(event);
            NowPlayingTheaterView view = theaterViewRef.get();
            if (active && view != null) {
                view.observeWindowTouch(action, downTime, eventTime, x, y);
            }
            return handled;
        }

        @Override public boolean dispatchKeyEvent(KeyEvent event) {
            return delegate.dispatchKeyEvent(event);
        }

        @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return delegate.dispatchKeyShortcutEvent(event);
        }

        @Override public boolean dispatchTrackballEvent(MotionEvent event) {
            return delegate.dispatchTrackballEvent(event);
        }

        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return delegate.dispatchGenericMotionEvent(event);
        }

        @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return delegate.dispatchPopulateAccessibilityEvent(event);
        }

        @Override public View onCreatePanelView(int featureId) {
            return delegate.onCreatePanelView(featureId);
        }

        @Override public boolean onCreatePanelMenu(int featureId, Menu menu) {
            return delegate.onCreatePanelMenu(featureId, menu);
        }

        @Override public boolean onPreparePanel(int featureId, View view, Menu menu) {
            return delegate.onPreparePanel(featureId, view, menu);
        }

        @Override public boolean onMenuOpened(int featureId, Menu menu) {
            return delegate.onMenuOpened(featureId, menu);
        }

        @Override public boolean onMenuItemSelected(int featureId, MenuItem item) {
            return delegate.onMenuItemSelected(featureId, item);
        }

        @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            delegate.onWindowAttributesChanged(attrs);
        }

        @Override public void onContentChanged() {
            delegate.onContentChanged();
        }

        @Override public void onWindowFocusChanged(boolean hasFocus) {
            if (!hasFocus && active) {
                NowPlayingTheaterView view = theaterViewRef.get();
                if (view != null) view.onHostWindowFocusLost();
            }
            delegate.onWindowFocusChanged(hasFocus);
        }

        @Override public void onAttachedToWindow() {
            delegate.onAttachedToWindow();
        }

        @Override public void onDetachedFromWindow() {
            delegate.onDetachedFromWindow();
        }

        @Override public void onPanelClosed(int featureId, Menu menu) {
            delegate.onPanelClosed(featureId, menu);
        }

        @Override public boolean onSearchRequested() {
            return delegate.onSearchRequested();
        }

        @Override public boolean onSearchRequested(SearchEvent searchEvent) {
            return delegate.onSearchRequested(searchEvent);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return delegate.onWindowStartingActionMode(callback);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback,
                                                               int type) {
            return delegate.onWindowStartingActionMode(callback, type);
        }

        @Override public void onActionModeStarted(ActionMode mode) {
            delegate.onActionModeStarted(mode);
        }

        @Override public void onActionModeFinished(ActionMode mode) {
            delegate.onActionModeFinished(mode);
        }

        @Override public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data,
                                                         Menu menu, int deviceId) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }

    private final class CachedArtworkTarget implements View.OnLayoutChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        final WeakReference<View> mediaRoot;
        final WeakReference<View> target;
        final List<WeakReference<View>> potentialVideos = new ArrayList<>();
        final List<WeakReference<View>> potentialCovers = new ArrayList<>();
        final List<ObservedGroup> observedGroups = new ArrayList<>();
        final NowPlayingArtworkTargetResolver.Kind kind;
        final NowPlayingLyricController.TargetInvalidationListener invalidationListener;
        final NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener;
        boolean invalidated;
        boolean invalidationNotified;
        boolean theaterInvalidationNotified;
        boolean theaterVideoEscalated;
        ViewTreeObserver registeredObserver;
        WeakReference<ViewGroup> trackedOverlay;
        boolean hasTrackedVideoBounds;
        int trackedVideoLeft;
        int trackedVideoTop;
        int trackedVideoRight;
        int trackedVideoBottom;
        private final int[] probeOverlayLoc = new int[2];
        private final int[] probeViewLoc = new int[2];
        private final Rect probeVisibleRect = new Rect();
        private final CachedVideoObserverState observerState;

        CachedArtworkTarget(View mediaRoot, View target, List<View> potentialVideos,
                            List<View> potentialCovers,
                            List<ViewGroup> observedGroups,
                            NowPlayingArtworkTargetResolver.Kind kind,
                            NowPlayingLyricController.TargetInvalidationListener invalidationListener,
                            NowPlayingLyricController.TheaterInvalidationListener theaterInvalidationListener) {
            this.mediaRoot = new WeakReference<>(mediaRoot);
            this.target = new WeakReference<>(target);
            this.kind = kind;
            this.invalidationListener = invalidationListener;
            this.theaterInvalidationListener = theaterInvalidationListener;
            this.observerState = new CachedVideoObserverState(kind, new CachedVideoObserverHost() {
                @Override public boolean hasActiveCachedVideo() {
                    return hasActivePotentialVideo();
                }

                @Override public boolean hasCachedVideoBoundsChanged() {
                    return hasActiveVideoBoundsChanged();
                }

                @Override public boolean hasDetachedTrackedView() {
                    return CachedArtworkTarget.this.hasDetachedTrackedView();
                }

                @Override public boolean hasObservedGroupChanged() {
                    return CachedArtworkTarget.this.hasObservedGroupChanged();
                }

                @Override public boolean hasActiveVideoInSubtree() {
                    return NowPlayingInjector.this.hasActiveVideoInSubtree(CachedArtworkTarget.this.mediaRoot.get());
                }

                @Override public boolean hasActiveVideoBoundsChangedInSubtree() {
                    return CachedArtworkTarget.this.hasActiveVideoBoundsChangedInSubtree(
                            CachedArtworkTarget.this.mediaRoot.get());
                }

                @Override public void markInvalidated() {
                    invalidated = true;
                }

                @Override public void notifyArtworkInvalidated(NowPlayingArtworkTargetResolver.Kind invalidKind) {
                    notifyInvalidation(invalidKind);
                }

                @Override public void notifyTheaterInvalidated(boolean videoAppeared) {
                    notifyTheaterInvalidation(videoAppeared);
                }
            });
            if (potentialVideos != null) {
                for (View video : potentialVideos) {
                    this.potentialVideos.add(new WeakReference<>(video));
                    if (video != null && video != mediaRoot) video.addOnLayoutChangeListener(this);
                }
            }
            if (potentialCovers != null) {
                for (View cover : potentialCovers) this.potentialCovers.add(new WeakReference<>(cover));
            }
            if (observedGroups != null) {
                for (ViewGroup group : observedGroups) this.observedGroups.add(new ObservedGroup(group));
            }
            if (mediaRoot != null) {
                mediaRoot.addOnLayoutChangeListener(this);
                registeredObserver = mediaRoot.getViewTreeObserver();
                registeredObserver.addOnGlobalLayoutListener(this);
                registeredObserver.addOnPreDrawListener(this);
            }
        }

        boolean isValid(FrameLayout content) {
            View root = mediaRoot.get();
            View targetView = target.get();
            if (invalidated || content == null || root == null || !root.isAttachedToWindow() || !root.isShown()
                    || targetView == null || !targetView.isAttachedToWindow() || !targetView.isShown()) return false;
            boolean activeVideo = hasActivePotentialVideo();
            if (kind == NowPlayingArtworkTargetResolver.Kind.COVER && activeVideo) return false;
            if (kind == NowPlayingArtworkTargetResolver.Kind.CANVAS && !activeVideo) return false;
            Rect contentRect = new Rect();
            Rect rootRect = new Rect();
            Rect targetRect = new Rect();
            if (!content.getGlobalVisibleRect(contentRect) || !root.getGlobalVisibleRect(rootRect)
                    || !targetView.getGlobalVisibleRect(targetRect)) return false;
            return Math.abs(rootRect.exactCenterX() - contentRect.exactCenterX())
                    <= Math.max(dp(24), contentRect.width() * 0.20f);
        }

        private boolean hasActivePotentialVideo() {
            for (WeakReference<View> reference : potentialVideos) {
                View video = reference.get();
                if (video != null && video.getVisibility() == View.VISIBLE && video.getAlpha() > 0.01f
                        && video.isShown() && video.getWidth() >= dp(80) && video.getHeight() >= dp(80)
                        && video.getGlobalVisibleRect(probeVisibleRect)
                        && probeVisibleRect.width() > 0 && probeVisibleRect.height() > 0) return true;
            }
            return false;
        }

        NowPlayingArtworkTargetResolver.TheaterResolution currentTheaterResolution(
                ViewGroup overlay, TheaterHostBinding binding) {
            if (overlay == null || overlay.getHeight() <= 0) {
                return new NowPlayingArtworkTargetResolver.TheaterResolution(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
            }
            int[] overlayLoc = new int[2];
            overlay.getLocationInWindow(overlayLoc);
            int[] viewLoc = new int[2];
            Rect visible = new Rect();
            View root = mediaRoot.get();
            List<NowPlayingArtworkTargetResolver.TheaterCandidate> candidates = new ArrayList<>();
            boolean hasActiveVideo = false;
            View pendingCanvasVideo = null;
            for (WeakReference<View> ref : potentialVideos) {
                View video = ref.get();
                if (video == null || !video.isAttachedToWindow()) continue;
                if (video.isShown() && video.getVisibility() == View.VISIBLE
                        && video.getAlpha() > 0.01f
                        && video.getWidth() >= dp(80) && video.getHeight() >= dp(80)) {
                    boolean vis = video.getGlobalVisibleRect(visible)
                            && visible.width() > 0 && visible.height() > 0;
                    if (!vis) continue;
                    video.getLocationInWindow(viewLoc);
                    int left = viewLoc[0] - overlayLoc[0];
                    int top = viewLoc[1] - overlayLoc[1];
                    hasActiveVideo = true;
                    candidates.add(new NowPlayingArtworkTargetResolver.TheaterCandidate(
                            NowPlayingArtworkTargetResolver.TheaterCandidateKind.VIDEO,
                            left, top, left + video.getWidth(), top + video.getHeight(), true));
                } else if (pendingCanvasVideo == null
                        && root != null && video.getParent() == root
                        && video.getVisibility() != View.GONE
                        && video.getWidth() >= dp(120) && video.getHeight() >= dp(120)) {
                    pendingCanvasVideo = video;
                }
            }
            View square = null;
            ImageView squareImage = null;
            boolean hasCanvasBackdrop = false;
            for (WeakReference<View> ref : potentialCovers) {
                View cover = ref.get();
                if (cover == null || !cover.isAttachedToWindow() || !cover.isShown()
                        || cover.getVisibility() != View.VISIBLE || cover.getAlpha() <= 0.01f
                        || cover.getWidth() < dp(120) || cover.getHeight() < dp(120)) continue;
                boolean vis = cover.getGlobalVisibleRect(visible)
                        && visible.width() > 0 && visible.height() > 0;
                if (!vis) continue;
                if (!(cover.getParent() instanceof ViewGroup)) continue;
                ViewGroup container = (ViewGroup) cover.getParent();
                if (root != null && container == root) {
                    // Canvas layouts (canvas_video_content while video_surface is still INVISIBLE
                    // / buffering, and canvas_image_content) place a full-bleed ImageView named
                    // "image" directly under music_container.
                    cover.getLocationInWindow(viewLoc);
                    int left = viewLoc[0] - overlayLoc[0];
                    int top = viewLoc[1] - overlayLoc[1];
                    hasCanvasBackdrop = true;
                    candidates.add(new NowPlayingArtworkTargetResolver.TheaterCandidate(
                            NowPlayingArtworkTargetResolver.TheaterCandidateKind.CANVAS_BACKDROP,
                            left, top, left + cover.getWidth(), top + cover.getHeight(), true));
                    continue;
                }
                float ratio = cover.getWidth() / (float) Math.max(1, cover.getHeight());
                if (ratio < 0.80f || ratio > 1.20f) continue;
                // Only square_cover_art_content wraps the cover image in cover_art_container.
                if (container.getParent() != root
                        || !"cover_art_container".equals(SpotifyViewTree.resourceEntryName(container))) continue;
                square = container;
                squareImage = cover instanceof ImageView ? (ImageView) cover : null;
                cover.getLocationInWindow(viewLoc);
                int left = viewLoc[0] - overlayLoc[0];
                int top = viewLoc[1] - overlayLoc[1];
                candidates.add(new NowPlayingArtworkTargetResolver.TheaterCandidate(
                        NowPlayingArtworkTargetResolver.TheaterCandidateKind.SQUARE_COVER,
                        left, top, left + cover.getWidth(), top + cover.getHeight(), true));
            }
            if (!hasActiveVideo && !hasCanvasBackdrop && pendingCanvasVideo != null
                    && root != null && root.isAttachedToWindow() && root.isShown()) {
                pendingCanvasVideo.getLocationInWindow(viewLoc);
                int left = viewLoc[0] - overlayLoc[0];
                int top = viewLoc[1] - overlayLoc[1];
                candidates.add(new NowPlayingArtworkTargetResolver.TheaterCandidate(
                        NowPlayingArtworkTargetResolver.TheaterCandidateKind.CANVAS_BACKDROP,
                        left, top, left + pendingCanvasVideo.getWidth(),
                        top + pendingCanvasVideo.getHeight(), true));
            }
            NowPlayingArtworkTargetResolver.TheaterResolution result =
                    NowPlayingArtworkTargetResolver.resolveTheaterMedia(candidates, overlay.getHeight());
            trackedOverlay = new WeakReference<>(overlay);
            if ((result.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT
                    || result.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE)
                    && result.target != null) {
                hasTrackedVideoBounds = true;
                trackedVideoLeft = result.target.fullLeft;
                trackedVideoTop = result.target.fullTop;
                trackedVideoRight = result.target.fullRight;
                trackedVideoBottom = result.target.fullBottom;
            } else {
                hasTrackedVideoBounds = false;
            }
            observerState.updateTrackedTheater(result.kind, hasTrackedVideoBounds);
            boolean cover = result.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER;
            binding.bindCover(cover ? square : null, cover ? squareImage : null);
            return result;
        }

        private boolean hasActiveVideoBoundsChanged() {
            if (!hasTrackedVideoBounds) return false;
            ViewGroup ov = trackedOverlay == null ? null : trackedOverlay.get();
            if (ov == null || !ov.isAttachedToWindow()) return false;
            ov.getLocationInWindow(probeOverlayLoc);
            int activeMatches = 0;
            for (WeakReference<View> ref : potentialVideos) {
                View video = ref.get();
                if (video == null || !video.isAttachedToWindow() || !video.isShown()
                        || video.getVisibility() != View.VISIBLE || video.getAlpha() <= 0.01f
                        || video.getWidth() < dp(80) || video.getHeight() < dp(80)) continue;
                if (!video.getGlobalVisibleRect(probeVisibleRect)
                        || probeVisibleRect.width() <= 0 || probeVisibleRect.height() <= 0) continue;
                video.getLocationInWindow(probeViewLoc);
                int left = probeViewLoc[0] - probeOverlayLoc[0];
                int top = probeViewLoc[1] - probeOverlayLoc[1];
                int right = left + video.getWidth();
                int bottom = top + video.getHeight();
                if (left != trackedVideoLeft || top != trackedVideoTop
                        || right != trackedVideoRight || bottom != trackedVideoBottom) {
                    return true;
                }
                activeMatches++;
            }
            return activeMatches == 0;
        }

        private boolean hasActiveVideoBoundsChangedInSubtree(View root) {
            if (!hasTrackedVideoBounds || root == null) return true;
            ViewGroup ov = trackedOverlay == null ? null : trackedOverlay.get();
            if (ov == null || !ov.isAttachedToWindow()) return true;
            ov.getLocationInWindow(probeOverlayLoc);
            final int[] activeMatches = {0};
            final boolean[] mismatch = {false};
            SpotifyViewTree.forEach(root, video -> {
                if (mismatch[0]) return;
                if (!isVideo(video, SpotifyViewTree.resourceEntryName(video))
                        || !video.isAttachedToWindow() || !video.isShown()
                        || video.getVisibility() != View.VISIBLE || video.getAlpha() <= 0.01f
                        || video.getWidth() < dp(80) || video.getHeight() < dp(80)) return;
                if (!video.getGlobalVisibleRect(probeVisibleRect)
                        || probeVisibleRect.width() <= 0 || probeVisibleRect.height() <= 0) return;
                video.getLocationInWindow(probeViewLoc);
                int left = probeViewLoc[0] - probeOverlayLoc[0];
                int top = probeViewLoc[1] - probeOverlayLoc[1];
                int right = left + video.getWidth();
                int bottom = top + video.getHeight();
                if (left != trackedVideoLeft || top != trackedVideoTop
                        || right != trackedVideoRight || bottom != trackedVideoBottom) {
                    mismatch[0] = true;
                    return;
                }
                activeMatches[0]++;
            });
            return mismatch[0] || activeMatches[0] == 0;
        }

        NowPlayingArtworkTargetResolver.Resolution currentResolution() {
            View targetView = target.get();
            Rect visible = new Rect();
            if (targetView == null || !targetView.getGlobalVisibleRect(visible)) {
                return new NowPlayingArtworkTargetResolver.Resolution(
                        NowPlayingArtworkTargetResolver.Kind.NONE, null);
            }
            NowPlayingArtworkTargetResolver.Candidate candidate =
                    new NowPlayingArtworkTargetResolver.Candidate(
                            kind == NowPlayingArtworkTargetResolver.Kind.CANVAS,
                            visible.left, visible.top, visible.right, visible.bottom);
            return new NowPlayingArtworkTargetResolver.Resolution(
                    kind, kind == NowPlayingArtworkTargetResolver.Kind.COVER ? candidate : null);
        }

        void detach() {
            View root = mediaRoot.get();
            if (root != null) root.removeOnLayoutChangeListener(this);
            for (WeakReference<View> ref : potentialVideos) {
                View video = ref.get();
                if (video != null) video.removeOnLayoutChangeListener(this);
            }
            ViewTreeObserver observer = registeredObserver;
            registeredObserver = null;
            ObserverRemoval saved = observer == null ? null : observerRemoval(observer);
            ViewTreeObserver current = root == null ? null : root.getViewTreeObserver();
            ObserverRemoval fallback = (current == null || current == observer)
                    ? null : observerRemoval(current);
            detachObservers(saved, fallback);
        }

        private ObserverRemoval observerRemoval(ViewTreeObserver observer) {
            return new ObserverRemoval() {
                @Override public boolean isAlive() {
                    return observer.isAlive();
                }

                @Override public void removeListeners() {
                    observer.removeOnGlobalLayoutListener(CachedArtworkTarget.this);
                    observer.removeOnPreDrawListener(CachedArtworkTarget.this);
                }
            };
        }

        private boolean hasDetachedTrackedView() {
            for (WeakReference<View> ref : potentialVideos) {
                View video = ref.get();
                if (video == null || !video.isAttachedToWindow()) return true;
            }
            for (WeakReference<View> ref : potentialCovers) {
                View cover = ref.get();
                if (cover == null || !cover.isAttachedToWindow()) return true;
            }
            return false;
        }

        private boolean hasObservedGroupChanged() {
            for (ObservedGroup observed : observedGroups) {
                if (observed.hasChanged()) return true;
            }
            return false;
        }

        @Override
        public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                boolean activeVideoLayout = v != mediaRoot.get()
                        && v.getVisibility() == View.VISIBLE && v.getAlpha() > 0.01f && v.isShown();
                observerState.onLayoutChange(activeVideoLayout);
            }
        }

        @Override
        public void onGlobalLayout() {
            observerState.onGlobalLayout();
        }

        @Override
        public boolean onPreDraw() {
            observerState.onPreDraw();
            return true;
        }

        private void notifyInvalidation(NowPlayingArtworkTargetResolver.Kind invalidKind) {
            if (invalidationNotified || invalidationListener == null) return;
            invalidationNotified = true;
            invalidationListener.onTargetInvalidated(invalidKind);
        }

        private void notifyTheaterInvalidation(boolean videoAppeared) {
            if (theaterInvalidationListener == null) return;
            if (theaterInvalidationNotified && (!videoAppeared || theaterVideoEscalated)) return;
            theaterInvalidationNotified = true;
            if (videoAppeared) theaterVideoEscalated = true;
            theaterInvalidationListener.onTheaterMediaInvalidated(videoAppeared);
        }
    }

    /**
     * Returns true only when a newly visible or inflated video surface is a positively identified
     * same-bounds portrait Canvas handoff (buffering {@code canvas_video_content} backdrop to live
     * {@code VideoSurfaceView}/{@code SurfaceView} at identical portrait bounds), so Theater can
     * keep {@code CANVAS_FULL} alive without blinking. Changed, landscape, or unknown video bounds
     * always return false so Theater clears synchronously before drawing.
     */
    static boolean isMatchingPortraitCanvasHandoff(
            NowPlayingArtworkTargetResolver.TheaterMediaKind trackedMediaKind,
            boolean hasTrackedVideoBounds,
            boolean activeVideoBoundsChanged
    ) {
        return trackedMediaKind == NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT
                && hasTrackedVideoBounds
                && !activeVideoBoundsChanged;
    }

    private boolean hasActiveVideoInSubtree(View root) {
        return SpotifyViewTree.first(root, view -> {
            if (!isVideo(view, SpotifyViewTree.resourceEntryName(view))
                    || !view.isAttachedToWindow() || !view.isShown()
                    || view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0.01f
                    || view.getWidth() < dp(80) || view.getHeight() < dp(80)) return false;
            Rect visible = new Rect();
            return view.getGlobalVisibleRect(visible)
                    && visible.width() > 0 && visible.height() > 0;
        }) != null;
    }

    private static boolean isVideo(View view, String entry) {
        return "video_surface".equals(entry) || "surface_view".equals(entry)
                || view instanceof SurfaceView || view instanceof TextureView
                || view.getClass().getName().toLowerCase(Locale.ROOT).contains("videosurface");
    }

    private static final class ObservedGroup {
        final WeakReference<ViewGroup> group;
        final int childCount;
        final int childrenIdentityHash;

        ObservedGroup(ViewGroup group) {
            this.group = new WeakReference<>(group);
            this.childCount = group == null ? -1 : group.getChildCount();
            this.childrenIdentityHash = computeChildrenIdentityHash(group);
        }

        boolean hasChanged() {
            ViewGroup g = group.get();
            if (g == null) return true;
            return g.getChildCount() != childCount
                    || computeChildrenIdentityHash(g) != childrenIdentityHash;
        }

        private static int computeChildrenIdentityHash(ViewGroup group) {
            if (group == null) return 0;
            int count = group.getChildCount();
            int hash = 1;
            for (int i = 0; i < count; i++) {
                hash = 31 * hash + System.identityHashCode(group.getChildAt(i));
            }
            return hash;
        }
    }

    interface CachedVideoObserverHost {
        boolean hasActiveCachedVideo();
        boolean hasCachedVideoBoundsChanged();
        boolean hasDetachedTrackedView();
        boolean hasObservedGroupChanged();
        boolean hasActiveVideoInSubtree();
        boolean hasActiveVideoBoundsChangedInSubtree();
        void markInvalidated();
        void notifyArtworkInvalidated(NowPlayingArtworkTargetResolver.Kind kind);
        void notifyTheaterInvalidated(boolean videoAppeared);
    }

    /**
     * Unified callback state machine shared by {@link CachedArtworkTarget#onLayoutChange},
     * {@link CachedArtworkTarget#onGlobalLayout}, and {@link CachedArtworkTarget#onPreDraw}.
     * Steady-state frames exit in O(1) without walking the view tree; any cached transition,
     * detached view, or observed child replacement validates the live subtree before deciding
     * whether {@code CANVAS_FULL} may stay visible without a synchronous clear.
     */
    static final class CachedVideoObserverState {
        private final NowPlayingArtworkTargetResolver.Kind kind;
        private final CachedVideoObserverHost host;
        private NowPlayingArtworkTargetResolver.TheaterMediaKind trackedMediaKind =
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE;
        private boolean hasTrackedVideoBounds;

        CachedVideoObserverState(NowPlayingArtworkTargetResolver.Kind kind,
                                 CachedVideoObserverHost host) {
            this.kind = kind;
            this.host = host;
        }

        void updateTrackedTheater(NowPlayingArtworkTargetResolver.TheaterMediaKind mediaKind,
                                  boolean hasVideoBounds) {
            this.trackedMediaKind = mediaKind == null
                    ? NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE : mediaKind;
            this.hasTrackedVideoBounds = hasVideoBounds;
        }

        void onLayoutChange(boolean activeVideoLayout) {
            host.markInvalidated();
            boolean liveVideoNow = activeVideoLayout || host.hasActiveVideoInSubtree();
            boolean videoAppeared = liveVideoNow && !isMatchingPortraitCanvasHandoff(
                    trackedMediaKind, hasTrackedVideoBounds,
                    host.hasActiveVideoBoundsChangedInSubtree());
            host.notifyTheaterInvalidated(videoAppeared);
        }

        void onGlobalLayout() {
            inspect(true);
        }

        void onPreDraw() {
            inspect(false);
        }

        private void inspect(boolean includeObservedGroups) {
            boolean activeCached = host.hasActiveCachedVideo();
            boolean transitionDetected =
                    (kind == NowPlayingArtworkTargetResolver.Kind.COVER && activeCached)
                            || (kind == NowPlayingArtworkTargetResolver.Kind.CANVAS && !activeCached)
                            || (kind == NowPlayingArtworkTargetResolver.Kind.NONE && activeCached)
                            || (activeCached && host.hasCachedVideoBoundsChanged())
                            || host.hasDetachedTrackedView()
                            || (includeObservedGroups && host.hasObservedGroupChanged());
            if (!transitionDetected) return;

            host.markInvalidated();
            boolean liveVideoNow = host.hasActiveVideoInSubtree();
            if (liveVideoNow && kind != NowPlayingArtworkTargetResolver.Kind.CANVAS) {
                host.notifyArtworkInvalidated(NowPlayingArtworkTargetResolver.Kind.CANVAS);
            }
            boolean videoAppeared = liveVideoNow && !isMatchingPortraitCanvasHandoff(
                    trackedMediaKind, hasTrackedVideoBounds,
                    host.hasActiveVideoBoundsChangedInSubtree());
            host.notifyTheaterInvalidated(videoAppeared);
        }
    }

    private static boolean isNamedCover(String entry) {
        String name = entry == null ? "" : entry.toLowerCase(Locale.ROOT);
        return "image".equals(name) || name.contains("cover")
                || name.contains("album") || name.contains("artwork");
    }

    private boolean isPlausibleCover(View view, String entry, Rect visible) {
        if (!isNamedCover(entry) || visible.width() < dp(120) || visible.height() < dp(120)) return false;
        float ratio = visible.width() / (float) Math.max(1, visible.height());
        if (ratio < 0.80f || ratio > 1.20f) return false;
        return visible.width() >= view.getWidth() * 0.80f && visible.height() >= view.getHeight() * 0.80f;
    }

    private void cancelRetry(Activity activity) {
        RetryState state;
        synchronized (retries) {
            state = retries.remove(activity);
        }
        if (state != null) state.cancel();
    }

    private void cancelAlignment(Activity activity) {
        AlignmentRetry retry;
        synchronized (alignments) {
            retry = alignments.remove(activity);
        }
        if (retry != null) retry.cancel();
    }

    private final class RetryState implements Runnable {
        private final Activity activity;
        private final View decor;
        private final long[] delaysMs;
        private int attempt;
        private boolean cancelled;

        RetryState(Activity activity, View decor) {
            this.activity = activity;
            this.decor = decor;
            this.delaysMs = retryDelaysForActivity(activity.getClass().getName());
        }

        void postNext() {
            if (cancelled || attempt >= delaysMs.length) return;
            long delay = delaysMs[attempt++];
            if (delay <= 0L) decor.post(this);
            else decor.postDelayed(this, delay);
        }

        void cancel() {
            cancelled = true;
            decor.removeCallbacks(this);
        }

        @Override
        public void run() {
            if (cancelled) return;
            if (inject(activity)) {
                synchronized (retries) {
                    if (retries.get(activity) == this) retries.remove(activity);
                }
                return;
            }
            postNext();
        }
    }

    private final class AlignmentRetry implements Runnable {
        private final Activity activity;
        private final View decor;
        private final View card;
        private final long[] delaysMs;
        private int attempt;
        private boolean cancelled;

        AlignmentRetry(Activity activity, View decor, View card) {
            this.activity = activity;
            this.decor = decor;
            this.card = card;
            this.delaysMs = alignmentDelaysForActivity(activity.getClass().getName());
        }

        void postNext() {
            if (cancelled || attempt >= delaysMs.length) return;
            long delay = delaysMs[attempt++];
            if (delay <= 0L) decor.post(this);
            else decor.postDelayed(this, delay);
        }

        void cancel() {
            cancelled = true;
            decor.removeCallbacks(this);
        }

        @Override
        public void run() {
            if (cancelled) return;
            if (alignCardLeftToContent(activity, card)) {
                synchronized (alignments) {
                    if (alignments.get(activity) == this) alignments.remove(activity);
                }
                return;
            }
            postNext();
        }
    }

    private boolean alignCardLeftToContent(Activity activity, View card) {
        try {
            if (card == null || card.getWidth() <= 0) return false;
            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) return false;
            View reference = SpotifyViewTree.firstNamed(content, "position_text");
            if (reference == null || reference.getWidth() <= 0) return false;
            int[] cardLocation = new int[2];
            int[] referenceLocation = new int[2];
            card.getLocationInWindow(cardLocation);
            reference.getLocationInWindow(referenceLocation);
            int delta = referenceLocation[0] - (cardLocation[0] + card.getPaddingLeft());
            // Spotify can move the native lyrics element when the now-playing layout changes.
            // Correct either direction, and allow a larger but still local adjustment; the old
            // positive-only 48dp guard left the injected card visibly offset on wider layouts.
            if (delta != 0 && Math.abs(delta) <= dp(256)) {
                card.setPadding(Math.max(0, card.getPaddingLeft() + delta), card.getPaddingTop(),
                        card.getPaddingRight(), card.getPaddingBottom());
            }
            return true;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * Resolves Spotify's native small-artwork {@link ImageView} directly to the left of
     * {@code track_info_nowplaying_view} inside {@code track_info_feedback_container}.
     *
     * <p>Checks the {@code startToEnd}/{@code leftToRight} constraint anchor on {@code trackInfoView}
     * first (matching Spotify's ConstraintLayout wiring without referencing obfuscated classes),
     * falling back to a square {@link ImageView} sibling placed before {@code trackInfoView}.
     */
    static ImageView findSmallArtChild(ViewGroup container, View trackInfoView,
                                       int minSizePx, int maxSizePx) {
        if (container == null || trackInfoView == null) return null;
        int count = container.getChildCount();
        if (count <= 0) return null;
        int anchoredId = readConstraintStartAnchorId(trackInfoView.getLayoutParams());
        int anchoredIndex = -1;
        int trackInfoIndex = -1;
        boolean[] isImage = new boolean[count];
        int[] widths = new int[count];
        int[] heights = new int[count];
        for (int i = 0; i < count; i++) {
            View child = container.getChildAt(i);
            if (child == null) continue;
            if (child == trackInfoView) {
                trackInfoIndex = i;
                continue;
            }
            if (child instanceof ImageView) {
                isImage[i] = true;
                if (anchoredId > 0 && child.getId() == anchoredId) {
                    anchoredIndex = i;
                }
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                if (lp != null) {
                    widths[i] = lp.width;
                    heights[i] = lp.height;
                }
            }
        }
        int selected = selectSmallArtIndex(
                anchoredIndex, trackInfoIndex, isImage, widths, heights, minSizePx, maxSizePx);
        return selected >= 0 ? (ImageView) container.getChildAt(selected) : null;
    }

    /** Pure selection helper for {@link #findSmallArtChild} (unit-tested on JVM). */
    static int selectSmallArtIndex(int anchoredIndex, int trackInfoIndex,
                                   boolean[] isImage, int[] widths, int[] heights,
                                   int minSizePx, int maxSizePx) {
        if (isImage == null || widths == null || heights == null) return -1;
        if (anchoredIndex >= 0 && anchoredIndex < isImage.length && isImage[anchoredIndex]) {
            return anchoredIndex;
        }
        int fallback = -1;
        int n = Math.min(isImage.length, Math.min(widths.length, heights.length));
        for (int i = 0; i < n; i++) {
            if (!isImage[i] || i == trackInfoIndex) continue;
            int w = widths[i];
            int h = heights[i];
            if (w <= 0 || w != h || w < minSizePx || w > maxSizePx) continue;
            if (trackInfoIndex >= 0 && i < trackInfoIndex) {
                return i;
            }
            if (fallback < 0) fallback = i;
        }
        return fallback;
    }

    /** Host port for {@link TheaterConversionState} (implemented by {@link TheaterHostBinding}). */
    interface ConversionHost<D, B> {
        boolean hasCover();
        void applyCoverHidden(boolean hidden, boolean animate);
        boolean hasSmallArt();
        boolean isSmallArtVisible();
        void setSmallArtVisible(boolean visible, boolean animate);
        void attachSmallArtPreDrawGuard();
        void detachSmallArtPreDrawGuard();
        void ensureSmallArtOutline();
        D currentSmallArtDrawable();
        B drawableBitmap(D drawable);
        boolean isBitmapRecycled(B bitmap);
        B currentCoverBitmap();
        void clearSmallArtDrawable();
        void clearSmallArtDrawableIfMatches(D expected);
        D installSmallArtBitmap(B bitmap);
        void applyFullBleedClip(boolean enabled);
    }

    /**
     * Authoritative conversion, fallback-artwork ownership, and detach/reattach state machine for
     * {@link TheaterHostBinding}. Runs identically on Android and JVM unit tests.
     */
    static final class TheaterConversionState<D, B> {
        private final ConversionHost<D, B> host;
        private boolean coverHiddenDesired;
        private boolean coverStateApplied;
        private boolean smallArtForcedVisible;
        private boolean fullBleedClipEnabled;
        private D lastFallbackDrawable;
        private B lastFallbackSourceBitmap;

        TheaterConversionState(ConversionHost<D, B> host) {
            this.host = host;
        }

        boolean isSmallArtForcedVisible() {
            return smallArtForcedVisible;
        }

        boolean isCoverHiddenDesired() {
            return coverHiddenDesired;
        }

        void onCoverChanged(boolean hasNewCover) {
            boolean keepHidden = coverHiddenDesired;
            coverStateApplied = false;
            if (hasNewCover && keepHidden) {
                setCoverHidden(true, false);
            }
            if (smallArtForcedVisible) {
                ensureSmallArtDrawable(null);
            }
        }

        void setCoverHidden(boolean hidden, boolean animate) {
            boolean shouldApply = shouldApplyCoverHiddenState(
                    coverHiddenDesired, coverStateApplied, hidden);
            coverHiddenDesired = hidden;
            if (!host.hasCover()) {
                coverStateApplied = false;
                return;
            }
            if (!shouldApply) return;
            coverStateApplied = true;
            host.applyCoverHidden(hidden, animate);
        }

        void setVideoLayoutConverted(boolean converted, boolean restoreSmallArtHidden, boolean animate) {
            setCoverHidden(converted, animate);
            if (converted) {
                boolean wasForced = smallArtForcedVisible;
                smallArtForcedVisible = true;
                host.attachSmallArtPreDrawGuard();
                if (host.hasSmallArt()) {
                    ensureSmallArtDrawable(null);
                    if (!host.isSmallArtVisible()) {
                        host.setSmallArtVisible(true, animate && !wasForced);
                    }
                }
            } else {
                boolean wasForced = smallArtForcedVisible;
                smallArtForcedVisible = false;
                host.detachSmallArtPreDrawGuard();
                detachFallbackDrawable();
                if (restoreSmallArtHidden && host.hasSmallArt() && host.isSmallArtVisible()) {
                    host.setSmallArtVisible(false, animate && wasForced);
                }
            }
        }

        void setSmallArtFallback(B bitmap) {
            if (bitmap == null || host.isBitmapRecycled(bitmap)) {
                detachFallbackDrawable();
                return;
            }
            if (!smallArtForcedVisible || !host.hasSmallArt()) return;
            ensureSmallArtDrawable(bitmap);
        }

        void detachFallbackDrawable() {
            if (lastFallbackDrawable != null) {
                host.clearSmallArtDrawableIfMatches(lastFallbackDrawable);
            }
            lastFallbackDrawable = null;
            lastFallbackSourceBitmap = null;
        }

        void ensureSmallArtDrawable(B explicitBitmap) {
            if (!host.hasSmallArt()) return;
            host.ensureSmallArtOutline();
            D current = host.currentSmallArtDrawable();
            B currentBitmap = current == null ? null : host.drawableBitmap(current);
            if (currentBitmap != null && host.isBitmapRecycled(currentBitmap)) {
                host.clearSmallArtDrawable();
                if (current == lastFallbackDrawable) {
                    lastFallbackDrawable = null;
                    lastFallbackSourceBitmap = null;
                }
                current = null;
                currentBitmap = null;
            }
            if (current != null && current != lastFallbackDrawable
                    && currentBitmap != null && !host.isBitmapRecycled(currentBitmap)) {
                // Spotify's own vh7/ig binder loaded a fresh non-recycled bitmap; do not overwrite it.
                lastFallbackDrawable = null;
                lastFallbackSourceBitmap = null;
                return;
            }
            B candidate = (explicitBitmap != null && !host.isBitmapRecycled(explicitBitmap))
                    ? explicitBitmap : null;
            if (candidate == null) {
                B coverBmp = host.currentCoverBitmap();
                if (coverBmp != null && !host.isBitmapRecycled(coverBmp)) candidate = coverBmp;
            }
            if (candidate != null
                    && (candidate != lastFallbackSourceBitmap || current != lastFallbackDrawable)) {
                lastFallbackDrawable = host.installSmallArtBitmap(candidate);
                lastFallbackSourceBitmap = candidate;
            }
        }

        void setFullBleedClipEnabled(boolean enabled) {
            if (fullBleedClipEnabled == enabled) return;
            fullBleedClipEnabled = enabled;
            host.applyFullBleedClip(enabled);
        }

        void onTheaterDetached() {
            setVideoLayoutConverted(false, true, false);
            setFullBleedClipEnabled(false);
        }
    }

    /** Pure transition decision: avoid cancelling an in-flight cover animation on steady frames. */
    static boolean shouldApplyCoverHiddenState(boolean currentDesired, boolean appliedToContainer,
                                               boolean nextDesired) {
        return !appliedToContainer || currentDesired != nextDesired;
    }

    private static int readConstraintStartAnchorId(ViewGroup.LayoutParams lp) {
        if (lp == null) return View.NO_ID;
        Class<?> cls = lp.getClass();
        for (String fieldName : new String[]{"startToEnd", "leftToRight"}) {
            try {
                java.lang.reflect.Field field = cls.getField(fieldName);
                if (field.getType() == int.class) {
                    int id = field.getInt(lp);
                    if (id > 0) return id;
                }
            } catch (Throwable ignored) {
            }
        }
        return View.NO_ID;
    }
}
