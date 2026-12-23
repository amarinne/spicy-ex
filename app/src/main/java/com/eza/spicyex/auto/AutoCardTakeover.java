package com.eza.spicyex.auto;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Session-scoped two-bit state machine and upstream RailWidget priority-rule rewriter for Cielo
 * full-card lyric takeover.
 *
 * <p>Fail-closed invariant: takeover is never enterable or active unless both the card-body hook
 * and the dock mini-player hook are installed, so playback controls are never hidden without a
 * promoted dock mini-player.
 */
final class AutoCardTakeover {
    enum RailOrientation { UNKNOWN, HORIZONTAL, VERTICAL }

    static final int REQUIRED_INACTIVE_RULES = 2;
    private boolean userTakeoverWanted;

    synchronized boolean isUserTakeoverWanted() {
        return userTakeoverWanted;
    }

    /** Enter takeover when tapping an actual displayed synced lyric line in compact mode. */
    synchronized boolean onCompactLyricTap(boolean displayingSyncedLyric, boolean dockHookInstalled,
                                           boolean cardBodyInstalled) {
        if (!displayingSyncedLyric || !dockHookInstalled || !cardBodyInstalled) return false;
        if (userTakeoverWanted) return false;
        userTakeoverWanted = true;
        return true;
    }

    /** Manually exit takeover when tapping anywhere on the full-card lyric canvas. */
    synchronized boolean onCardCanvasTap() {
        if (!userTakeoverWanted) return false;
        userTakeoverWanted = false;
        return true;
    }

    /** Reset session-scoped takeover intent on Android Auto disconnect or fresh connection. */
    synchronized boolean onDisconnect() {
        if (!userTakeoverWanted) return false;
        userTakeoverWanted = false;
        return true;
    }

    /**
     * Evaluate whether full-card lyric takeover and dock mini-player promotion are effectively
     * active right now. Auto-exits without clearing {@link #userTakeoverWanted} on unsynced songs,
     * intro/outro/pause-hold, weather takeover, or non-Spotify cards, and auto-resumes on the next
     * eligible synced song.
     */
    synchronized boolean isEffectiveActive(boolean hasSyncedLyrics, boolean isCardSpotify,
                                           boolean wantsLyrics, boolean weatherVisible,
                                           boolean dockHookInstalled, boolean cardBodyInstalled,
                                           boolean cardFitAllowed) {
        return userTakeoverWanted
                && hasSyncedLyrics
                && isCardSpotify
                && wantsLyrics
                && !weatherVisible
                && dockHookInstalled
                && cardBodyInstalled
                && cardFitAllowed;
    }

    /** Pure predicate: compact surface taps trigger takeover ONLY on displayed synced lyrics. */
    static boolean canTapCompactToEnter(String target, boolean active, boolean creditOutro,
                                        boolean interlude, boolean musicNote, boolean stress,
                                        boolean hasMountedPrimary, boolean hasSyncedLyrics,
                                        String presentation, boolean takeoverAvailable) {
        boolean compact = "player".equals(target) || AutoSurfaceFit.TARGET_PLAYER_META.equals(target);
        return compact
                && takeoverAvailable
                && active
                && !creditOutro
                && !interlude
                && !musicNote
                && !stress
                && hasMountedPrimary
                && hasSyncedLyrics
                && "lyric".equals(presentation);
    }

    /** Pure predicate: full-card canvas always accepts taps anywhere to manually exit takeover. */
    static boolean canTapToExit(String target) {
        return AutoSurfaceFit.TARGET_PLAYER_CARD.equals(target);
    }

    /**
     * Pure fail-closed predicate: whether Gearhead's active rail will actually draw the promoted
     * mini-player widget.
     *
     * <p>Horizontal docks always render {@code RailWidgetUiState}. Vertical rails refuse to render
     * it unless {@code SystemUi__vertical_rail_widget_enabled},
     * {@code SystemUi__vertical_rail_widget_enabled_all} (including AA Patch's override when
     * installed), or {@code isHeroLayout} is true. Unresolved or unobserved rails fail closed.
     */
    static boolean canDockRenderWidget(RailOrientation orientation,
                                       boolean vertWidgetFlag,
                                       boolean vertWidgetAllFlag,
                                       boolean isHeroLayout,
                                       boolean railCheckResolved) {
        if (!railCheckResolved || orientation == null) return false;
        if (orientation == RailOrientation.HORIZONTAL) return true;
        if (orientation == RailOrientation.VERTICAL) {
            return vertWidgetFlag || vertWidgetAllFlag || isHeroLayout;
        }
        return false;
    }

    /** Returns true when any higher-priority dock condition ({@code IN_CALL}, {@code NAVIGATION}) is active. */
    static boolean isAnyConditionTrue(Object[] conditions, Method liveDataGetValue) {
        if (conditions == null || conditions.length == 0 || liveDataGetValue == null) return false;
        for (Object cond : conditions) {
            if (cond == null) continue;
            try {
                if (Boolean.TRUE.equals(liveDataGetValue.invoke(cond))) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /**
     * Rewrite every {@code (condLiveData, MutableLiveData(INACTIVE))} entry in Gearhead's upstream
     * {@code RailWidgetVM} priority list to {@code (booleanAnd(condLiveData, notTakeoverDockLd), valLd)}.
     *
     * <p>Leaves higher-priority {@code IN_CALL} and {@code NAVIGATION} entries and the {@code MEDIA}
     * entry untouched so calls and turn-by-turn alerts always outrank the promoted media mini-player.
     *
     * @return number of {@code INACTIVE} rules wrapped (expected 2: {@code !show_rail_widget} and
     *     {@code dashboardVisible}).
     */
    @SuppressWarnings("unchecked")
    static int rewriteInactivePriorityRules(List<Object> rules,
                                            Class<?> pairClass,
                                            Field pairFirstField,
                                            Field pairSecondField,
                                            Constructor<?> pairCtor,
                                            Method liveDataGetValue,
                                            Method liveDataBooleanAnd,
                                            Object inactiveEnumValue,
                                            Object notTakeoverDockLd) throws Exception {
        return rewriteInactivePriorityRules(rules, pairClass, pairFirstField, pairSecondField,
                pairCtor, liveDataGetValue, liveDataBooleanAnd, inactiveEnumValue, null,
                notTakeoverDockLd, null);
    }

    /**
     * Rewrite {@code INACTIVE} rules and optionally collect higher-priority ({@code IN_CALL},
     * {@code NAVIGATION}) condition LiveDatas so takeover yields while a call or nav alert owns
     * the dock widget slot.
     */
    @SuppressWarnings("unchecked")
    static int rewriteInactivePriorityRules(List<Object> rules,
                                            Class<?> pairClass,
                                            Field pairFirstField,
                                            Field pairSecondField,
                                            Constructor<?> pairCtor,
                                            Method liveDataGetValue,
                                            Method liveDataBooleanAnd,
                                            Object inactiveEnumValue,
                                            Object mediaEnumValue,
                                            Object notTakeoverDockLd,
                                            List<Object> higherPriorityConditions) throws Exception {
        if (rules == null || pairClass == null || pairFirstField == null || pairSecondField == null
                || pairCtor == null || liveDataGetValue == null || liveDataBooleanAnd == null
                || inactiveEnumValue == null || notTakeoverDockLd == null) {
            return 0;
        }
        int wrapped = 0;
        for (int i = 0; i < rules.size(); i++) {
            Object entry = rules.get(i);
            if (entry == null || !pairClass.isInstance(entry)) continue;
            Object condLd = pairFirstField.get(entry);
            Object valLd = pairSecondField.get(entry);
            if (condLd == null || valLd == null) continue;
            Object value = liveDataGetValue.invoke(valLd);
            if (value == inactiveEnumValue) {
                Object gatedCond = liveDataBooleanAnd.invoke(null, condLd, notTakeoverDockLd);
                if (gatedCond == null) continue;
                rules.set(i, pairCtor.newInstance(gatedCond, valLd));
                wrapped++;
            } else if (higherPriorityConditions != null && mediaEnumValue != null
                    && value != null && value != mediaEnumValue) {
                higherPriorityConditions.add(condLd);
            }
        }
        return wrapped;
    }
}
