package com.eza.spicyex.hooks;

import static com.eza.spicyex.hooks.NativeLyricsUtils.dp;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;
import static com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.os.Build;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.eza.spicyex.Diagnostics;
import com.eza.spicyex.R;
import com.eza.spicyex.References;
import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.SpotifyTrack;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import com.eza.spicyex.xposed.platform.XpHooks;
import com.eza.spicyex.xposed.platform.XpLog;
import com.eza.spicyex.xposed.platform.XpReflect;

/** Owns Spotify activity takeover, entry injection, keepalive, and native shell root mount. */
final class LyricsActivityTakeoverHook {
    private static final String LYRICS_FULLSCREEN_ACTIVITY =
            "com.spotify.lyrics.fullscreenview.page.LyricsFullscreenPageActivity";
    private static final int TAG_NATIVE_SPICY_ROOT = 0x53504C53; // SPLS
    private static final int TAG_EXTRA_LYRICS_BUTTON = 0x53504C58; // SPLX
    private static final int TAG_MINI_PLAYER_LYRICS_BUTTON = 0x53504C4D; // SPLM
    private static final int TAG_COVERED_SIBLINGS = 0x53504C43; // SPLC
    private static final long KEEP_LYRICS_ACTIVITY_AFTER_MOUNT_MS = 3500L;
    private static final long[] EXTRA_INJECTION_DELAYS_MS = {450L, 950L, 1400L, 2400L};
    private static final long[] NOW_PLAYING_EXTRA_DELAYS_MS = {0L, 40L, 120L, 300L, 700L, 1400L};
    private static final long MINI_PLAYER_STEADY_RETRY_MS = 3000L;
    private static final long MINI_PLAYER_STEADY_RETRY_MAX_MS = 10 * 60 * 1000L;

    private static final WeakHashMap<Activity, Long> EXPLICIT_LYRICS_EXIT_UNTIL_MS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> KEEP_LYRICS_ACTIVITY_UNTIL_MS = new WeakHashMap<>();
    // Exact-class method lookups bypass subclass overrides, so one Activity-level
    // back hook is not enough (see ensureLegacyBackCoverage). Each declaring
    // class+method pair is covered once per process.
    private static final Set<String> LEGACY_BACK_COVERED =
            Collections.synchronizedSet(new HashSet<>());
    // A back key observed at dispatch means a shortly-following finish is
    // user-initiated even when no onBackPressed override ran (a view consumed
    // the key and finished directly). Consumed-without-finish presses expire.
    private static final WeakHashMap<Activity, Long> BACK_PRESS_UNTIL_MS = new WeakHashMap<>();
    private static final long BACK_PRESS_EXIT_WINDOW_MS = 2500L;
    // Owns takeover arming, active session survival across rotation, and fresh-open vs
    // rotation-continuation reveal detection.
    private static final TakeoverSessionState SESSION_STATE = new TakeoverSessionState();

    private final NativeSpicyLyricsHook host;
    private final NowPlayingInjector nowPlayingInjector;
    private final WeakHashMap<Activity, ExtraInjectionRetry> extraInjectionRetries = new WeakHashMap<>();
    private final WeakHashMap<Activity, OnBackInvokedCallback> backCallbacks = new WeakHashMap<>();
    private final WeakHashMap<View, MiniPlayerButtonBinding> miniPlayerBindings = new WeakHashMap<>();

    LyricsActivityTakeoverHook(NativeSpicyLyricsHook host, NowPlayingInjector nowPlayingInjector) {
        this.host = host;
        this.nowPlayingInjector = nowPlayingInjector;
    }

    void hook() {
        NativeSpicyLyricsHook.dbgEnter("hookLyricsActivityLifecycle");
        XpHooks.findAfter(Activity.class, "onCreate", "takeover:Activity#onCreate", param -> {
            Activity activity = (Activity) param.thisObject;
            if (isLyricsFullscreenActivity(activity)) {
                // No system-back registration here: native Spotify screens stay untouched.
                // Registration happens only after takeover ownership is established.
                if (activateNativeTakeover(activity) != TakeoverActivation.NONE) {
                    ensureSystemBackCallback(activity);
                    XpLog.log(NativeSpicyLyricsHook.TAG
                            + " lyrics activity onCreate (takeover) " + activity.getClass().getName());
                }
                // else: opened via Spotify's native lyric card - leave Spotify's screen untouched.
            } else {
                scheduleExtraLyricsButtonInjection(activity);
            }
        }, android.os.Bundle.class);

        XpHooks.findAfter(Activity.class, "onResume", "takeover:Activity#onResume", param -> {
            Activity activity = (Activity) param.thisObject;
            References.setCurrentActivity(activity);
            if (isLyricsFullscreenActivity(activity)) {
                if (activateNativeTakeover(activity) != TakeoverActivation.NONE) {
                    ensureSystemBackCallback(activity);
                    ensureLegacyBackCoverage(activity);
                }
                // else: native lyric card opened Spotify's own screen - do not take over.
            } else {
                scheduleExtraLyricsButtonInjection(activity);
            }
        });

        XpHooks.findAfter(Activity.class, "onWindowFocusChanged", "takeover:Activity#onWindowFocusChanged",
                param -> {
                    if (!((boolean) param.args[0])) return;
                    Activity activity = (Activity) param.thisObject;
                    if (!isLyricsFullscreenActivity(activity)) return;
                    // Explicit exit must not rearm while the old root still exists: focus
                    // transitions during the exit animation would otherwise remount/re-register.
                    if (isExplicitLyricsExit(activity)) {
                        unregisterSystemBackCallback(activity);
                        return;
                    }
                    if (activateNativeTakeover(activity) != TakeoverActivation.NONE) {
                        ensureSystemBackCallback(activity);
                        ensureLegacyBackCoverage(activity);
                        mountNativeSpicyRoot(activity);
                    }
                }, boolean.class);

        XpHooks.findBefore(Activity.class, "onDestroy", "takeover:Activity#onDestroy", param -> {
            Activity activity = (Activity) param.thisObject;
            cancelExtraLyricsButtonInjection(activity);
            nowPlayingInjector.destroy(activity);
            if (!isLyricsFullscreenActivity(activity)) return;
            unregisterSystemBackCallback(activity);
            // Keep takeover state through every lyrics-page destroy. Spotify may report a
            // track-change rotation as a normal destroy, and the old content root can already
            // be detached before this hook runs. Non-lyrics onResume and explicit back clear it.
            removeNativeSpicyRoot(activity);
        });

        XpHooks.findAfter(Activity.class, "onPause", "takeover:Activity#onPause", param -> {
            Activity activity = (Activity) param.thisObject;
            cancelExtraLyricsButtonInjection(activity);
            nowPlayingInjector.stop(activity); // quiet the now-playing card ticker
        });

        XpHooks.findBefore(Activity.class, "onBackPressed", "takeover:Activity#onBackPressed", param -> {
            handleLegacyActivityBack((Activity) param.thisObject, param);
        });

        // Back keys reach views before any onBackPressed override runs. On the legacy path
        // (notably the API-32 Fold), offer Back-up to owned shell layers first; otherwise an open
        // editor sheet is skipped and Spotify exits the whole lyrics activity. When no shell
        // layer consumes it, record Back-down and leave Spotify's normal handling untouched.
        XpHooks.findBefore(Activity.class, "dispatchKeyEvent", "takeover:Activity#dispatchKeyEvent", param -> {
            handleActivityKeyForBack((Activity) param.thisObject, param);
        }, KeyEvent.class);

        XpHooks.findBefore(Activity.class, "finish", "takeover:Activity#finish", param -> {
            Activity activity = (Activity) param.thisObject;
            // A back press observed at dispatch promotes this finish to an
            // explicit exit (clearing the session) instead of suppressing it.
            if (isLyricsFullscreenActivity(activity) && consumeRecentBackPress(activity)) {
                markExplicitLyricsExit(activity);
            }
            if (!shouldKeepLyricsActivityOpen(activity)) return;
            XpLog.log(NativeSpicyLyricsHook.TAG
                    + " suppressed non-explicit lyrics activity finish to keep native renderer open");
            param.setResult(null);
        });
    }

    boolean isNativeSpicyEnabled(Activity activity) {
        try {
            return SpotifyPlusConfig.from(activity).get(Settings.NATIVE_SPICY_ENABLED);
        } catch (Throwable ignored) {
            return true;
        }
    }

    void markExplicitLyricsExit(Activity activity) {
        if (activity == null) return;
        SESSION_STATE.markExplicitExit(); // user is leaving - end the session (next open stays native)
        synchronized (EXPLICIT_LYRICS_EXIT_UNTIL_MS) {
            EXPLICIT_LYRICS_EXIT_UNTIL_MS.put(activity, SystemClock.elapsedRealtime() + 1200);
        }
        // End owned-back handling immediately so the exit animation/focus transition
        // cannot rearm it while the old root still exists. Destroy also unregisters.
        unregisterSystemBackCallback(activity);
    }

    private boolean isExplicitLyricsExit(Activity activity) {
        if (activity == null) return false;
        synchronized (EXPLICIT_LYRICS_EXIT_UNTIL_MS) {
            Long until = EXPLICIT_LYRICS_EXIT_UNTIL_MS.get(activity);
            return until != null && SystemClock.elapsedRealtime() <= until;
        }
    }

    // Legacy back path shared by every onBackPressed declaring class (see
    // ensureLegacyBackCoverage). Legacy path (API <33, or predictive back
    // off): the dispatcher callback never runs, so finish explicitly instead
    // of relying on Spotify's onBackPressed to finish. Inactive native
    // screens fall through untouched.
    private void handleLegacyActivityBack(Activity activity, XpHooks.XpParam param) {
        if (activity == null) return;
        if (!isLyricsFullscreenActivity(activity)) {
            if (nowPlayingInjector.consumeArtworkBack(activity)) param.setResult(null);
            return;
        }
        // An override that calls super would otherwise exit twice; the first
        // firing already marked the exit and finished.
        if (isExplicitLyricsExit(activity)) {
            param.setResult(null);
            return;
        }
        if (!shouldInterceptLyricsBack(SESSION_STATE.isActive(), hasNativeSpicyRoot(activity))) return;
        param.setResult(null);
        // The lyrics screen closes its own layers first (share sheet, line picker, editor).
        if (shellConsumesBack(activity)) return;
        markExplicitLyricsExit(activity);
        activity.finish();
    }

    // getDeclaredMethod lookups are exact-class only, so an onBackPressed
    // override in the concrete lyrics activity (or its androidx base) bypasses
    // the Activity-level hook while its finish() still hits our suppression:
    // back then does nothing and the screen looks stuck. Cover each declaring
    // class once, lazily, from an activity instance that carries the host
    // classloader. Misses fail silent and keep the old behavior.
    private void ensureLegacyBackCoverage(Activity activity) {
        if (activity == null || !isLyricsFullscreenActivity(activity)) return;
        coverHostMethod(activity.getClass(), "onBackPressed");
        coverHostMethod(activity.getClass(), "dispatchKeyEvent");
        Class<?> component = XpReflect.findClassIfExists(
                "androidx.activity.ComponentActivity", activity.getClass().getClassLoader());
        coverHostMethod(component, "onBackPressed");
        coverHostMethod(component, "dispatchKeyEvent");
    }

    private void coverHostMethod(Class<?> clazz, String method) {
        if (clazz == null || clazz == Activity.class) return;
        String key = clazz.getName() + "#" + method;
        synchronized (LEGACY_BACK_COVERED) {
            if (!LEGACY_BACK_COVERED.add(key)) return;
        }
        try {
            Class<?>[] params = "dispatchKeyEvent".equals(method)
                    ? new Class<?>[]{KeyEvent.class} : new Class<?>[0];
            if (clazz.getDeclaredMethod(method, params) == null) return;
        } catch (NoSuchMethodException missing) {
            return;
        }
        XpLog.log(NativeSpicyLyricsHook.TAG + " covering " + method + " override in " + clazz.getName());
        try {
            if ("dispatchKeyEvent".equals(method)) {
                XpHooks.hookAllMethods(clazz, method, "takeover:Activity#dispatchKeyEvent-override",
                        (XpHooks.Before) param -> handleActivityKeyForBack(
                                (Activity) param.thisObject, param));
            } else {
                XpHooks.hookAllMethods(clazz, method, "takeover:Activity#onBackPressed-override",
                        (XpHooks.Before) param -> handleLegacyActivityBack(
                                (Activity) param.thisObject, param));
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleActivityKeyForBack(Activity activity, XpHooks.XpParam param) {
        if (activity == null || !isLyricsFullscreenActivity(activity)) return;
        if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof KeyEvent)) return;
        KeyEvent event = (KeyEvent) param.args[0];
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP
                && shouldInterceptLyricsBack(SESSION_STATE.isActive(), hasNativeSpicyRoot(activity))
                && shellConsumesBack(activity)) {
            synchronized (BACK_PRESS_UNTIL_MS) {
                BACK_PRESS_UNTIL_MS.remove(activity);
            }
            param.setResult(true);
            return;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_DOWN) {
            synchronized (BACK_PRESS_UNTIL_MS) {
                BACK_PRESS_UNTIL_MS.put(activity, SystemClock.elapsedRealtime() + BACK_PRESS_EXIT_WINDOW_MS);
            }
        }
    }

    private static boolean consumeRecentBackPress(Activity activity) {
        if (activity == null) return false;
        synchronized (BACK_PRESS_UNTIL_MS) {
            Long until = BACK_PRESS_UNTIL_MS.remove(activity);
            return until != null && SystemClock.elapsedRealtime() <= until;
        }
    }

    // Owned-overlay back only: registered after takeover ownership is established    // (active session), never on native Spotify screens. No host-dispatch fallback:
    // unregistered screens keep normal host handling untouched.
    private void ensureSystemBackCallback(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < 33) return;
        if (!isLyricsFullscreenActivity(activity)) return;
        if (isExplicitLyricsExit(activity)) return;
        if (!SESSION_STATE.isActive()) return;
        synchronized (backCallbacks) {
            if (backCallbacks.containsKey(activity)) return;
            OnBackInvokedCallback callback = () -> {
                // Registration implies ownership; re-check for races without ever
                // delegating to deprecated host handling from inside the callback.
                if (!shouldInterceptLyricsBack(SESSION_STATE.isActive(), hasNativeSpicyRoot(activity))) {
                    unregisterSystemBackCallback(activity);
                    return;
                }
                // This callback outranks everything else on the dispatcher, so the layout editor
                // never saw a back press and back closed the whole lyrics screen mid-edit. Ask
                // the shell first: the editor's sheet closes, then the editor, then the screen.
                if (shellConsumesBack(activity)) return;
                markExplicitLyricsExit(activity);
                activity.finish();
            };
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
            backCallbacks.put(activity, callback);
        }
    }

    private void unregisterSystemBackCallback(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < 33) return;
        synchronized (backCallbacks) {
            OnBackInvokedCallback callback = backCallbacks.remove(activity);
            if (callback != null) activity.getOnBackInvokedDispatcher()
                    .unregisterOnBackInvokedCallback(callback);
        }
    }

    void markLyricsActivityKeepWindow(Activity activity) {
        if (activity == null) return;
        synchronized (KEEP_LYRICS_ACTIVITY_UNTIL_MS) {
            KEEP_LYRICS_ACTIVITY_UNTIL_MS.put(
                    activity,
                    SystemClock.elapsedRealtime() + KEEP_LYRICS_ACTIVITY_AFTER_MOUNT_MS
            );
        }
    }

    private void scheduleExtraLyricsButtonInjection(Activity activity) {
        if (activity == null) return;
        try {
            if (!isNativeSpicyEnabled(activity)) return;
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor == null) return;
            cancelExtraLyricsButtonInjection(activity);
            ExtraInjectionRetry retry = new ExtraInjectionRetry(activity, decor);
            synchronized (extraInjectionRetries) {
                extraInjectionRetries.put(activity, retry);
            }
            retry.postNext();
            nowPlayingInjector.schedule(activity);
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " schedule extra lyrics injection failed: " + t);
        }
    }

    private boolean injectExtraLyricsButton(Activity activity) {
        try {
            if (activity == null || activity.isFinishing()
                    || isLyricsFullscreenActivity(activity)
                    || !isNativeSpicyEnabled(activity)) return true;
            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) return false;
            if (content.findViewWithTag(TAG_EXTRA_LYRICS_BUTTON) != null) return true;

            // The Share/Queue cluster (accessory_row) is an R8-obfuscated ConstraintLayout. Add the
            // entry button to its parent and position it into the empty footer space after layout.
            // Looked up first, by its resource id: this runs every few seconds for minutes in the
            // single main activity (the mini player alone passes the now-playing check), and the
            // name-based scan plus the now-playing check walked the whole view tree each time.
            View rowView = accessoryRow(activity, content);
            if (rowView == null || !rowView.isShown() || rowView.getWidth() == 0) return false;
            if (!isLikelyNowPlayingScreen(activity, content)) return false;
            ViewGroup buttonHost = rowView.getParent() instanceof ViewGroup ? (ViewGroup) rowView.getParent() : null;
            if (buttonHost == null) return false;
            if (buttonHost.findViewWithTag(TAG_EXTRA_LYRICS_BUTTON) != null) return true;
            int side = rowView.getHeight() > 0 ? rowView.getHeight() : dp(48);
            View button = createExtraLyricsRowButton(activity);
            buttonHost.addView(button, new ViewGroup.LayoutParams(side, side));
            button.setTranslationX((buttonHost.getWidth() - side) / 2f);
            button.setTranslationY(rowView.getTop() + (rowView.getHeight() - side) / 2f);
            XpLog.log(NativeSpicyLyricsHook.TAG
                    + " inserted Extra lyrics ♪ centered in footer in " + activity.getClass().getName());
            return true;
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " inject extra lyrics button failed: " + t);
            return false;
        }
    }

    private void cancelExtraLyricsButtonInjection(Activity activity) {
        ExtraInjectionRetry retry;
        synchronized (extraInjectionRetries) {
            retry = extraInjectionRetries.remove(activity);
        }
        if (retry != null) retry.cancel();
    }

    private final class ExtraInjectionRetry implements Runnable {
        private final Activity activity;
        private final View decor;
        private final long[] delaysMs;
        private int attempt;
        private long steadyElapsedMs;
        private boolean cancelled;
        private boolean extraDoneOnce;

        ExtraInjectionRetry(Activity activity, View decor) {
            this.activity = activity;
            this.decor = decor;
            this.delaysMs = NowPlayingInjector.isNowPlayingActivityName(activity.getClass().getName())
                    ? NOW_PLAYING_EXTRA_DELAYS_MS : EXTRA_INJECTION_DELAYS_MS;
        }

        void postNext() {
            if (cancelled) return;
            if (attempt < delaysMs.length) {
                long delay = delaysMs[attempt++];
                if (delay <= 0L) decor.post(this);
                else decor.postDelayed(this, delay);
                return;
            }
            // injectExtraLyricsButton's target (accessory_row) is only reached post-playback
            // (NowPlayingActivity), so it's always ready within this burst. The mini-player bar
            // lives on every screen but stays uninflated/GONE until the very first track starts
            // playing in this activity's lifetime, which can happen long after this burst - so
            // once the burst is spent, keep polling steadily (bounded, not forever) instead of
            // giving up permanently.
            if (activity.isFinishing() || steadyElapsedMs >= MINI_PLAYER_STEADY_RETRY_MAX_MS) return;
            steadyElapsedMs += MINI_PLAYER_STEADY_RETRY_MS;
            decor.postDelayed(this, MINI_PLAYER_STEADY_RETRY_MS);
        }

        void cancel() {
            cancelled = true;
            decor.removeCallbacks(this);
        }

        @Override
        public void run() {
            if (cancelled) return;
            // Once the footer button lands it's done for good; no need to keep re-scanning for
            // it every steady-retry tick alongside the mini-player poll.
            boolean extraDone = extraDoneOnce || injectExtraLyricsButton(activity);
            extraDoneOnce = extraDone;
            boolean miniPlayerDone = injectMiniPlayerLyricsButton(activity);
            if (extraDone && miniPlayerDone) {
                synchronized (extraInjectionRetries) {
                    if (extraInjectionRetries.get(activity) == this) extraInjectionRetries.remove(activity);
                }
                return;
            }
            postNext();
        }
    }

    /**
     * Adds a button to the persistent mini player that jumps straight to Spicy's fullscreen
     * lyrics. Runs on every non-lyrics activity since the mini player bar is a global overlay,
     * not tied to one screen. Returns true once handled (or once determined not applicable) so
     * the retry loop can stop; false to keep retrying while the bar is not laid out yet.
     */
    // now_playing_bar.xml constants (decompiled from the host APK): play_pause_button is a
    // direct child of now_playing_bar_layout, 40dp square, end-aligned to the bar's right edge
    // with an 8dp margin. It renders through Spotify's own lazy Encore view-stub component,
    // which can report getWidth()==0 indefinitely even once visibly on screen — so position
    // relative to the BAR's own (always-reliable) measured width instead of the button's.
    private static final int PLAY_PAUSE_BUTTON_DP = 40;
    private static final int PLAY_PAUSE_MARGIN_END_DP = 8;

    private boolean injectMiniPlayerLyricsButton(Activity activity) {
        try {
            if (activity == null || activity.isFinishing() || isLyricsFullscreenActivity(activity)
                    || !isNativeSpicyEnabled(activity)) return true;
            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) return false;
            View existingButton = content.findViewWithTag(TAG_MINI_PLAYER_LYRICS_BUTTON);
            if (!SpotifyPlusConfig.from(activity).get(Settings.MINI_PLAYER_LYRICS_ICON)) {
                if (existingButton != null) {
                    unbindMiniPlayerButton(existingButton);
                    content.removeView(existingButton); // toggled off live
                }
                return true;
            }
            View bar = SpotifyViewTree.firstNamed(content, "now_playing_bar_layout");
            boolean barLaidOut = bar != null && bar.isShown() && bar.getWidth() > 0;
            // Landscape case: wide screens replace the bottom bar with a persistent left-rail
            // side panel (now_playing_mini_container). Same button, toggle, and fullscreen
            // launch — only the anchor changes: left of the player header's + button
            // (animated_heart_button) instead of left of the bar's device icon. Gated on
            // landscape so the portrait path below pays no extra tree walk.
            View sidebar = null;
            View heart = null;
            if (!barLaidOut && isLandscape(activity)) {
                sidebar = SpotifyViewTree.firstNamed(content, "now_playing_mini_container");
                if (sidebar != null && sidebar.isShown() && sidebar.getWidth() > 0) {
                    heart = SpotifyViewTree.firstNamed(sidebar, "animated_heart_button");
                }
            }
            boolean sidebarLaidOut = heart != null && heart.isShown() && heart.getWidth() > 0;
            if (existingButton != null) {
                // Safety-net re-sync at the steady poll's cadence (seconds, not frames): the bar's
                // own OnLayoutChangeListener below does not fire for every reason the button can
                // end up stale relative to the bar (e.g. screen off/on with unchanged bar bounds).
                if (barLaidOut) {
                    repositionMiniPlayerButton(existingButton, bar, content, dp(PLAY_PAUSE_BUTTON_DP),
                            SpotifyViewTree.firstNamed(bar, "connect_destination_button"),
                            SpotifyViewTree.firstNamed(bar, "tracks_carousel_view"));
                } else if (sidebarLaidOut) {
                    repositionMiniPlayerSidebarButton(existingButton, content,
                            dp(PLAY_PAUSE_BUTTON_DP), heart);
                }
                return true;
            }
            if (!barLaidOut && !sidebarLaidOut) {
                XpLog.log(NativeSpicyLyricsHook.TAG
                        + " mini player: now_playing_bar_layout not laid out yet in "
                        + activity.getClass().getName());
                return false;
            }
            if (sidebarLaidOut) {
                int side = dp(PLAY_PAUSE_BUTTON_DP);
                View button = createMiniPlayerLyricsButton(activity);
                content.addView(button, new FrameLayout.LayoutParams(side, side));
                button.bringToFront();
                View[] heartRef = {heart};
                View sidebarRef = sidebar;
                Runnable reposition = () -> repositionMiniPlayerSidebarButton(
                        button, content, side, heartRef[0]);
                reposition.run();
                MiniPlayerFollowBurst followBurst = createMiniPlayerFollowBurst(activity, button, reposition);
                View.OnLayoutChangeListener layoutListener = (v, l, t, r, b2, ol, ot, or_, ob) -> {
                    heartRef[0] = SpotifyViewTree.firstNamed(sidebarRef, "animated_heart_button");
                    followBurst.trigger();
                };
                bindMiniPlayerButton(button, sidebarRef, layoutListener, followBurst);
                XpLog.log(NativeSpicyLyricsHook.TAG
                        + " inserted mini player lyrics button (sidebar) in "
                        + activity.getClass().getName());
                return true;
            }
            // Presence (not shown/width) confirms the bar's content actually finished inflating,
            // without depending on this view-stub's own unreliable measured size.
            if (SpotifyViewTree.firstNamed(bar, "play_pause_button") == null) {
                XpLog.log(NativeSpicyLyricsHook.TAG
                        + " mini player: play_pause_button not present yet in "
                        + activity.getClass().getName());
                return false;
            }

            // now_playing_bar_layout is a MotionLayout: a child added directly to it that isn't
            // referenced in its MotionScene's ConstraintSets gets silently zero-sized/dropped by
            // MotionLayout's own layout pass on the next transition. Adding it to the activity's
            // plain content FrameLayout instead, positioned in screen coordinates derived from
            // the bar's live location, sidesteps MotionLayout's constraint system entirely.
            int side = dp(PLAY_PAUSE_BUTTON_DP);
            View button = createMiniPlayerLyricsButton(activity);
            content.addView(button, new FrameLayout.LayoutParams(side, side));
            button.bringToFront();
            // Resolved once (an O(view count) tree walk) and cached, not re-resolved on every
            // reposition. Re-resolved only when a real bar layout change is observed, since the
            // device icon can legitimately appear/disappear later.
            View[] connectButtonRef = {SpotifyViewTree.firstNamed(bar, "connect_destination_button")};
            View[] carouselRef = {SpotifyViewTree.firstNamed(bar, "tracks_carousel_view")};
            Runnable reposition = () -> repositionMiniPlayerButton(
                    button, bar, content, side, connectButtonRef[0], carouselRef[0]);
            reposition.run();
            // now_playing_bar_scene.xml's default_size <-> large_size transition is a continuous,
            // drag-driven MotionLayout animation, not a series of discrete layout passes - a plain
            // OnLayoutChangeListener only fires once a transition actually settles, so during the
            // transition itself this floating button would visibly lag behind the real bar content.
            // The frame-driven follow loop below only runs for a bounded burst right after such a
            // change instead of indefinitely (a permanent per-frame tree walk on Spotify's main
            // thread is exactly the kind of never-ending stutter this codebase already fixed once).
            MiniPlayerFollowBurst followBurst = createMiniPlayerFollowBurst(activity, button, reposition);
            View.OnLayoutChangeListener layoutListener = (v, l, t, r, b2, ol, ot, or_, ob) -> {
                connectButtonRef[0] = SpotifyViewTree.firstNamed(bar, "connect_destination_button");
                carouselRef[0] = SpotifyViewTree.firstNamed(bar, "tracks_carousel_view");
                followBurst.trigger();
            };
            bindMiniPlayerButton(button, bar, layoutListener, followBurst);

            XpLog.log(NativeSpicyLyricsHook.TAG
                    + " inserted mini player lyrics button in " + activity.getClass().getName()
                    + " anchoredToConnect=" + (connectButtonRef[0] != null && connectButtonRef[0].isShown()));
            return true;
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " inject mini player lyrics button failed: " + t);
            return true; // don't retry forever on a real failure
        }
    }

    private static final long MINI_PLAYER_FOLLOW_BURST_MS = 500L;

    private MiniPlayerFollowBurst createMiniPlayerFollowBurst(
            Activity activity, View button, Runnable reposition) {
        return new MiniPlayerFollowBurst(new MiniPlayerFollowBurst.FrameHost() {
            private android.view.Choreographer.FrameCallback activeCallback;

            @Override public long nanoTime() {
                return System.nanoTime();
            }

            @Override public boolean isAlive() {
                return !activity.isFinishing() && button.isAttachedToWindow();
            }

            @Override public void postFrame(Runnable frameStep) {
                if (activeCallback == null) {
                    activeCallback = frameTimeNanos -> frameStep.run();
                }
                android.view.Choreographer.getInstance().postFrameCallback(activeCallback);
            }

            @Override public void cancelFrame(Runnable frameStep) {
                if (activeCallback != null) {
                    android.view.Choreographer.getInstance().removeFrameCallback(activeCallback);
                }
            }
        }, reposition, MINI_PLAYER_FOLLOW_BURST_MS * 1_000_000L);
    }

    private void bindMiniPlayerButton(
            View button, View anchor, View.OnLayoutChangeListener layoutListener,
            MiniPlayerFollowBurst followBurst) {
        anchor.addOnLayoutChangeListener(layoutListener);
        java.lang.ref.WeakReference<View> anchorRef = new java.lang.ref.WeakReference<>(anchor);
        java.lang.ref.WeakReference<View> buttonRef = new java.lang.ref.WeakReference<>(button);
        View.OnAttachStateChangeListener attachListener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}

            @Override public void onViewDetachedFromWindow(View v) {
                unbindMiniPlayerButton(v);
            }
        };
        MiniPlayerButtonBinding binding = new MiniPlayerButtonBinding(() -> {
            View target = anchorRef.get();
            if (target != null) target.removeOnLayoutChangeListener(layoutListener);
            followBurst.cancel();
            View btn = buttonRef.get();
            if (btn != null) btn.removeOnAttachStateChangeListener(attachListener);
        });
        button.addOnAttachStateChangeListener(attachListener);
        MiniPlayerButtonBinding previous;
        synchronized (miniPlayerBindings) {
            previous = miniPlayerBindings.put(button, binding);
        }
        if (previous != null && previous != binding) previous.unbind();
    }

    private void unbindMiniPlayerButton(View button) {
        if (button == null) return;
        MiniPlayerButtonBinding binding;
        synchronized (miniPlayerBindings) {
            binding = miniPlayerBindings.remove(button);
        }
        if (binding != null) binding.unbind();
    }

    /** Idempotent cleanup handle tying a floating mini-player button to its bar listener + burst. */
    static final class MiniPlayerButtonBinding {
        private final Runnable teardown;
        private boolean unbound;

        MiniPlayerButtonBinding(Runnable teardown) {
            this.teardown = teardown;
        }

        void unbind() {
            if (unbound) return;
            unbound = true;
            if (teardown != null) teardown.run();
        }

        boolean isUnbound() {
            return unbound;
        }
    }

    /** Single extendable Choreographer follow loop per mini-player button (never stacks callbacks). */
    static final class MiniPlayerFollowBurst {
        interface FrameHost {
            long nanoTime();
            boolean isAlive();
            void postFrame(Runnable frameStep);
            void cancelFrame(Runnable frameStep);
        }

        private final FrameHost host;
        private final Runnable reposition;
        private final long burstDurationNanos;
        private boolean scheduled;
        private boolean stopped;
        private long deadlineNanos;
        private final Runnable frameStep = this::onFrame;

        MiniPlayerFollowBurst(FrameHost host, Runnable reposition, long burstDurationNanos) {
            this.host = host;
            this.reposition = reposition;
            this.burstDurationNanos = burstDurationNanos;
        }

        void trigger() {
            if (stopped || !host.isAlive()) return;
            long nextDeadline = host.nanoTime() + burstDurationNanos;
            if (nextDeadline > deadlineNanos) deadlineNanos = nextDeadline;
            if (!scheduled) {
                scheduled = true;
                host.postFrame(frameStep);
            }
        }

        void cancel() {
            stopped = true;
            if (scheduled) {
                scheduled = false;
                host.cancelFrame(frameStep);
            }
        }

        boolean isScheduled() {
            return scheduled;
        }

        private void onFrame() {
            scheduled = false;
            if (stopped || !host.isAlive()) return;
            reposition.run();
            if (!stopped && host.isAlive() && host.nanoTime() < deadlineNanos) {
                scheduled = true;
                host.postFrame(frameStep);
            }
        }
    }

    /**
     * now_playing_bar.xml + its MotionScene (decompiled): left-to-right the bar reads carousel,
     * connect_destination_button (device icon), skippable_ad_view_stub (usually gone but its slot
     * in the chain still isn't free), add_to_button, play_pause_button - every one of those four
     * slots is a real, always-occupied control per the scene's ConstraintSet, so there is no empty
     * gap anywhere inside that cluster to drop a button into. The only actually free space is the
     * carousel's own flexible zone immediately left of the device icon - encroaching there just
     * trims the track-title marquee a bit, it doesn't sit on top of a real control.
     */
    // Smallest height each mini player bar has had: its normal, ad-free control-row height.
    private static final java.util.Map<View, Integer> NORMAL_BAR_HEIGHT = new java.util.WeakHashMap<>();

    private void repositionMiniPlayerButton(View button, View bar, View content, int side,
                                             View connectButton, View carousel) {
        try {
            int[] barLoc = new int[2];
            int[] contentLoc = new int[2];
            bar.getLocationOnScreen(barLoc);
            content.getLocationOnScreen(contentLoc);
            float barLeftInContent = barLoc[0] - contentLoc[0];
            float barTopInContent = barLoc[1] - contentLoc[1];
            float x;
            if (connectButton != null && connectButton.isShown() && connectButton.getWidth() > 0) {
                int[] connLoc = new int[2];
                connectButton.getLocationOnScreen(connLoc);
                x = (connLoc[0] - contentLoc[0]) - dp(4) - side;
            } else {
                // Device icon not laid out: still stay left of the whole 3-button cluster
                // (connect + add + play), not just play_pause_button alone.
                x = barLeftInContent + bar.getWidth() - dp(PLAY_PAUSE_MARGIN_END_DP) - side * 3 - dp(8);
            }
            button.setX(x);
            // Vertically: the bar's control row, not the whole bar. During an ad Spotify grows the
            // bar (the ad video/label above the controls), and centring on that pushed the button
            // up into the middle of it while the real controls stayed at the bottom.
            int barHeight = bar.getHeight();
            Integer normal = NORMAL_BAR_HEIGHT.get(bar);
            if (barHeight > 0 && (normal == null || barHeight < normal)) {
                NORMAL_BAR_HEIGHT.put(bar, barHeight);
                normal = barHeight;
            }
            float centreY;
            if (connectButton != null && connectButton.isShown() && connectButton.getHeight() > 0) {
                int[] connLoc = new int[2];
                connectButton.getLocationOnScreen(connLoc);
                centreY = (connLoc[1] - contentLoc[1]) + connectButton.getHeight() / 2f;
            } else {
                int row = normal == null ? barHeight : normal;
                centreY = controlRowCenterY(barTopInContent, barHeight, row);
            }
            button.setY(centreY - side / 2f);
            // This button is a floating overlay, not a real MotionLayout participant, so the
            // marquee track title still scrolls straight into our button's space rather than
            // making room for it on its own. Push the carousel's own end margin out to actually
            // free that space, reapplied every time (MotionLayout's own transitions reassert the
            // ConstraintSet's original margin otherwise).
            if (carousel != null && carousel.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams carouselLp =
                        (ViewGroup.MarginLayoutParams) carousel.getLayoutParams();
                int wantedEndMargin = side + dp(8);
                if (carouselLp.getMarginEnd() < wantedEndMargin) {
                    carouselLp.setMarginEnd(wantedEndMargin);
                    carousel.setLayoutParams(carouselLp);
                }
            }
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " reposition mini player button failed: " + t);
        }
    }

    static float controlRowCenterY(float barTop, int barHeight, int normalRowHeight) {
        return barTop + barHeight - normalRowHeight / 2f;
    }

    private View createMiniPlayerLyricsButton(Activity activity) {
        ImageButton button = new ImageButton(activity);
        button.setTag(TAG_MINI_PLAYER_LYRICS_BUTTON);
        button.setContentDescription("Open Spicy lyrics");
        // House mark (mic + sparkles), same as the footer entry button — not a Lucide glyph.
        NativeIconButtons.setModuleIcon(button, activity, R.drawable.ic_spicy_lyrics_page);
        button.setColorFilter(NativeIconButtons.ICON_TINT);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(9), dp(9), dp(9), dp(9));
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> launchNativeLyricsFullscreen(activity));
        return button;
    }

    private static boolean isLandscape(Activity activity) {
        try {
            return activity.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Landscape anchor for the same mini-player button: pins it left of the side panel's +
     * button in screen coordinates derived from +'s live location (the panel is a plain
     * container, so the floating-overlay trick applies here exactly as on the portrait
     * bar). Observed Fold 3 landscape geometry: side panel 552px at 480dpi, header + at
     * [384,1140][552,1308]. Pure overlay — long titles may slide under the mic's space
     * rather than mutating the panel's unproven layout params.
     */
    private void repositionMiniPlayerSidebarButton(View button, View content, int side, View heart) {
        try {
            if (heart == null || !heart.isShown() || heart.getWidth() == 0) return;
            int[] heartLoc = new int[2];
            int[] contentLoc = new int[2];
            heart.getLocationOnScreen(heartLoc);
            content.getLocationOnScreen(contentLoc);
            button.setX((heartLoc[0] - contentLoc[0]) - dp(4) - side);
            button.setY((heartLoc[1] - contentLoc[1]) + (heart.getHeight() - side) / 2f);
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " reposition sidebar button failed: " + t);
        }
    }

    private View createExtraLyricsRowButton(Activity activity) {
        ImageButton button = new ImageButton(activity);
        button.setTag(TAG_EXTRA_LYRICS_BUTTON);
        button.setContentDescription("Open Spicy lyrics");
        NativeIconButtons.setModuleIcon(button, activity, R.drawable.ic_spicy_lyrics_page);
        button.setColorFilter(NativeIconButtons.ICON_TINT);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(13), dp(13), dp(13), dp(13));
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> launchNativeLyricsFullscreen(activity));
        return button;
    }

    private int accessoryRowId;

    private View accessoryRow(Activity activity, View content) {
        if (accessoryRowId == 0) {
            accessoryRowId = activity.getResources().getIdentifier(
                    "accessory_row", "id", activity.getPackageName());
            if (accessoryRowId == 0) accessoryRowId = View.NO_ID;
        }
        if (accessoryRowId != View.NO_ID) return content.findViewById(accessoryRowId);
        return SpotifyViewTree.firstNamed(content, "accessory_row");
    }

    private boolean isLikelyNowPlayingScreen(Activity activity, View root) {
        String activityName = activity == null ? "" : activity.getClass().getName().toLowerCase(Locale.ROOT);
        if (activityName.contains("settings") || activityName.contains("lyrics")) return false;
        if (isNowPlayingClass(activityName)) return true;
        View nowPlayingView = SpotifyViewTree.first(root, view ->
                view.isShown() && isNowPlayingClass(view.getClass().getName().toLowerCase(Locale.ROOT)));
        if (nowPlayingView != null) return true;
        SpotifyTrack track = host.getCurrentTrackSafely();
        return track != null
                && !isBlank(trackIdFromUri(track.uri))
                && containsVisibleText(root, track.title)
                && containsVisibleText(root, track.artist);
    }

    private static boolean isNowPlayingClass(String name) {
        return name.contains("nowplaying") || name.contains("now_playing");
    }

    private boolean containsVisibleText(View root, String needle) {
        if (isBlank(needle)) return false;
        String normalizedNeedle = needle.trim().toLowerCase(Locale.ROOT);
        return SpotifyViewTree.first(root, view -> {
            if (!view.isShown() || !(view instanceof TextView)) return false;
            CharSequence text = ((TextView) view).getText();
            return text != null && text.toString().trim().toLowerCase(Locale.ROOT).contains(normalizedNeedle);
        }) != null;
    }

    boolean launchNativeLyricsFullscreen(Activity activity) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
            SESSION_STATE.arm();
            Intent intent = new Intent();
            intent.setClassName(activity.getPackageName(), LYRICS_FULLSCREEN_ACTIVITY);
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            activity.startActivity(intent);
            XpLog.log(NativeSpicyLyricsHook.TAG
                    + " launched native lyrics fullscreen (takeover armed) from Extra lyrics button");
            return true;
        } catch (Throwable t) {
            SESSION_STATE.disarm();
            XpLog.log(NativeSpicyLyricsHook.TAG + " launch native lyrics fullscreen failed: " + t);
            return false;
        }
    }

    enum TakeoverActivation {
        NONE,
        FRESH_OPEN,
        ROTATION_CONTINUATION
    }

    /** Tracks takeover arming vs rotation reattach so fresh opens keep their fade-up entrance. */
    static final class TakeoverSessionState {
        private volatile boolean armed;
        private volatile boolean active;
        private volatile boolean mountedOnce;

        void arm() {
            armed = true;
            mountedOnce = false;
        }

        void disarm() {
            armed = false;
        }

        boolean isActive() {
            return active;
        }

        TakeoverActivation activate(boolean isLyricsActivity, boolean explicitExit, boolean hasRoot) {
            if (!isLyricsActivity || explicitExit) return TakeoverActivation.NONE;
            if (active || hasRoot) {
                return mountedOnce ? TakeoverActivation.ROTATION_CONTINUATION
                        : TakeoverActivation.FRESH_OPEN;
            }
            if (!armed) return TakeoverActivation.NONE;
            armed = false;
            active = true;
            mountedOnce = false;
            return TakeoverActivation.FRESH_OPEN;
        }

        boolean consumeRotationContinuation() {
            boolean continuation = mountedOnce;
            active = true;
            mountedOnce = true;
            return continuation;
        }

        void markExplicitExit() {
            active = false;
            mountedOnce = false;
        }
    }

    private TakeoverActivation activateNativeTakeover(Activity activity) {
        return SESSION_STATE.activate(
                isLyricsFullscreenActivity(activity),
                isExplicitLyricsExit(activity),
                hasNativeSpicyRoot(activity));
    }

    private boolean isStayInLyricsEnabled(Activity activity) {
        try {
            return LyricsShellChromeConfig.read(SpotifyPlusConfig.from(activity)).stayInLyrics;
        } catch (Throwable ignored) {
            return true;
        }
    }

    // Pure back/finish decision matrix (unit-tested): user back must exit even while
    // track-change/rotation finishes stay suppressed; inactive native screens stay untouched.
    static boolean shouldInterceptLyricsBack(boolean sessionActive, boolean hasRoot) {
        return sessionActive || hasRoot;
    }

    static boolean shouldSuppressLyricsFinish(boolean stayInLyricsEnabled,
                                              boolean nativeSpicyEnabled,
                                              boolean sessionActive,
                                              boolean explicitExit) {
        if (!nativeSpicyEnabled) return false;
        if (!stayInLyricsEnabled) return false;
        if (!sessionActive) return false;
        return !explicitExit;
    }

    private boolean shouldKeepLyricsActivityOpen(Activity activity) {
        if (!isLyricsFullscreenActivity(activity)) return false;
        // Spotify invalidates and finishes its fullscreen lyrics activity after some track
        // changes. During rotation that finish can happen before our recreated root mounts, so
        // root presence and short keep windows are not stable ownership signals. The takeover
        // session is stable; explicit back clears it before calling finish.
        boolean explicitExit;
        synchronized (EXPLICIT_LYRICS_EXIT_UNTIL_MS) {
            Long until = EXPLICIT_LYRICS_EXIT_UNTIL_MS.get(activity);
            explicitExit = until != null && SystemClock.elapsedRealtime() <= until;
        }
        return shouldSuppressLyricsFinish(isStayInLyricsEnabled(activity),
                isNativeSpicyEnabled(activity), SESSION_STATE.isActive(), explicitExit);
    }

    static boolean isLyricsFullscreenActivity(Activity activity) {
        return activity != null && LYRICS_FULLSCREEN_ACTIVITY.equals(activity.getClass().getName());
    }

    private void mountNativeSpicyRoot(Activity activity) {
        NativeSpicyLyricsHook.dbg("mountNativeSpicyRoot",
                "activity=" + (activity == null ? "null" : activity.getClass().getName()));
        try {
            if (activity == null || activity.isFinishing()
                    || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
            if (!isLyricsFullscreenActivity(activity)) return;
            if (isExplicitLyricsExit(activity)) {
                unregisterSystemBackCallback(activity);
                return;
            }
            if (!isNativeSpicyEnabled(activity)) {
                removeNativeSpicyRoot(activity);
                return;
            }
            ensureSystemBackCallback(activity);

            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) {
                XpLog.log(NativeSpicyLyricsHook.TAG + " content root missing");
                return;
            }

            View existing = content.findViewWithTag(TAG_NATIVE_SPICY_ROOT);
            if (existing instanceof NativeSpicyShellView) {
                SESSION_STATE.consumeRotationContinuation();
                ((NativeSpicyShellView) existing).start();
                if (existing.getAlpha() >= 1f) hideCoveredSiblings(content, existing);
                ensureSystemBackCallback(activity);
                return;
            }

            // False on the session's first mount (even though onCreate/onResume already activated
            // the session for back/finish ownership); true on rotation recreate after first mount.
            boolean rotationContinuation = SESSION_STATE.consumeRotationContinuation();
            ensureSystemBackCallback(activity);

            NativeSpicyShellView root = new NativeSpicyShellView(host, activity);
            root.setTag(TAG_NATIVE_SPICY_ROOT);
            // Rotation reattach: panel was already visible a moment ago, show it instantly
            // without fading in. Fresh open: start invisible and fade up to announce arrival.
            if (rotationContinuation) {
                root.setAlpha(1f);
                root.setTranslationY(0f);
            } else {
                root.setAlpha(0f);
                root.setTranslationY(NativeLyricsUtils.dp(24));
            }
            content.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            markLyricsActivityKeepWindow(activity);
            root.start();
            if (!rotationContinuation) {
                root.animate().alpha(1f).translationY(0f).setDuration(260)
                        .withEndAction(() -> hideCoveredSiblings(content, root)).start();
            } else {
                hideCoveredSiblings(content, root);
            }
            XpLog.log(NativeSpicyLyricsHook.TAG + " mounted native Spicy renderer shell");
            Diagnostics.event("renderer", "mount_state",
                    Diagnostics.context("surface", "fullscreen", "mounted", "true"));
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " mount failed: " + t);
            Diagnostics.event("renderer", "mount_state", t,
                    Diagnostics.context("surface", "fullscreen", "mounted", "false"));
        }
    }

    private void removeNativeSpicyRoot(Activity activity) {
        NativeSpicyLyricsHook.dbg("removeNativeSpicyRoot",
                "activity=" + (activity == null ? "null" : activity.getClass().getName()));
        try {
            FrameLayout content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            View existing = content.findViewWithTag(TAG_NATIVE_SPICY_ROOT);
            if (existing instanceof NativeSpicyShellView) {
                NativeSpicyShellView shell = (NativeSpicyShellView) existing;
                // Before any fade-out: the page underneath must be drawn again once the shell
                // stops covering it.
                restoreCoveredSiblings(shell);
                // Host activity may already be leaving for rotation or a track-driven recreate.
                // Do not rely on an exit animation callback from a detached window to stop the
                // shell; that callback can be skipped, leaving stale subscriptions alive.
                if (activity.isDestroyed() || activity.isFinishing() || activity.isChangingConfigurations()) {
                    shell.stop();
                    content.removeView(shell);
                    return;
                }
                shell.animate().alpha(0f).translationY(NativeLyricsUtils.dp(24)).setDuration(220).withEndAction(() -> {
                    try {
                        shell.stop();
                        content.removeView(shell);
                    } catch (Throwable t) {
                        XpLog.log(NativeSpicyLyricsHook.TAG + " remove animation cleanup failed: " + t);
                    }
                }).start();
                XpLog.log(NativeSpicyLyricsHook.TAG + " removed native Spicy shell");
            }
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " remove failed: " + t);
        }
        // Rotation keeps the session (and its owned back) alive across remount; only release
        // owned back when ownership itself ended. Explicit exit and destroy unregister directly.
        if (!SESSION_STATE.isActive()) unregisterSystemBackCallback(activity);
    }

    /**
     * Spotify's own lyrics page (a full-screen ComposeView) stays mounted under the opaque shell.
     * Left VISIBLE it is still recorded and rasterized every frame behind the lyrics - a whole
     * extra screen of drawing, plus Compose's own lyric animations - without a single pixel of it
     * ever reaching the display. Hiding it once the shell fully covers it changes nothing on
     * screen; it stays attached and laid out, so anything reading its views still works.
     */
    private static void hideCoveredSiblings(FrameLayout content, View root) {
        try {
            if (content == null || root == null || root.getParent() != content) return;
            if (root.getTag(TAG_COVERED_SIBLINGS) != null) return;
            java.util.ArrayList<View> hidden = new java.util.ArrayList<>();
            int rootIndex = content.indexOfChild(root);
            for (int i = 0; i < rootIndex; i++) {
                View child = content.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                child.setVisibility(View.INVISIBLE);
                hidden.add(child);
            }
            root.setTag(TAG_COVERED_SIBLINGS, hidden);
        } catch (Throwable t) {
            XpLog.log(NativeSpicyLyricsHook.TAG + " hide covered page failed: " + t);
        }
    }

    private static void restoreCoveredSiblings(View root) {
        try {
            Object tag = root == null ? null : root.getTag(TAG_COVERED_SIBLINGS);
            if (!(tag instanceof java.util.List)) return;
            root.setTag(TAG_COVERED_SIBLINGS, null);
            for (Object o : (java.util.List<?>) tag) {
                // Only undo our own change; Spotify may have hidden the view itself meanwhile.
                if (o instanceof View && ((View) o).getVisibility() == View.INVISIBLE) {
                    ((View) o).setVisibility(View.VISIBLE);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean shellConsumesBack(Activity activity) {
        try {
            FrameLayout content = activity.findViewById(android.R.id.content);
            View root = content == null ? null : content.findViewWithTag(TAG_NATIVE_SPICY_ROOT);
            return root instanceof NativeSpicyShellView && ((NativeSpicyShellView) root).consumeBack();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean hasNativeSpicyRoot(Activity activity) {
        try {
            if (activity == null) return false;
            FrameLayout content = activity.findViewById(android.R.id.content);
            return content != null && content.findViewWithTag(TAG_NATIVE_SPICY_ROOT) instanceof NativeSpicyShellView;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
