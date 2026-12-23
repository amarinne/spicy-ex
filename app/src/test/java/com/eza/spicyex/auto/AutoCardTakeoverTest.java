package com.eza.spicyex.auto;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoCardTakeoverTest {

    public enum FakeRailWidgetType {
        INACTIVE,
        NAVIGATION,
        IN_CALL,
        MEDIA
    }

    public static final class FakeLiveData<T> {
        private final Supplier<T> supplier;
        private T value;

        public FakeLiveData(T initial) {
            this.value = initial;
            this.supplier = null;
        }

        public FakeLiveData(Supplier<T> supplier) {
            this.supplier = supplier;
        }

        public Object getValue() {
            return supplier != null ? supplier.get() : value;
        }

        public void setValue(Object next) {
            @SuppressWarnings("unchecked")
            T cast = (T) next;
            this.value = cast;
        }

        public static FakeLiveData<Boolean> booleanAnd(FakeLiveData<Boolean> a, FakeLiveData<Boolean> b) {
            return new FakeLiveData<>(() -> Boolean.TRUE.equals(a.getValue()) && Boolean.TRUE.equals(b.getValue()));
        }
    }

    public static final class FakePair {
        public final Object a;
        public final Object b;

        public FakePair(Object first, Object second) {
            this.a = first;
            this.b = second;
        }
    }

    private static FakeRailWidgetType evaluatePriorityTable(List<Object> rules) {
        for (Object item : rules) {
            FakePair pair = (FakePair) item;
            @SuppressWarnings("unchecked")
            FakeLiveData<Boolean> cond = (FakeLiveData<Boolean>) pair.a;
            @SuppressWarnings("unchecked")
            FakeLiveData<FakeRailWidgetType> val = (FakeLiveData<FakeRailWidgetType>) pair.b;
            if (Boolean.TRUE.equals(cond.getValue())) {
                return (FakeRailWidgetType) val.getValue();
            }
        }
        return FakeRailWidgetType.INACTIVE;
    }

    @Test public void tapOnSyncedCompactLyricEntersTakeoverAndIgnoresNonLyricStates() {
        AutoCardTakeover sm = new AutoCardTakeover();
        assertFalse(sm.isUserTakeoverWanted());

        // Non-lyric states in compact mode must NOT be tappable or enter takeover.
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                AutoSurfaceFit.TARGET_PLAYER_META, true, false, true, true, false, true, false, "note", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "player", true, false, true, false, false, true, true, "dots", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "player", true, true, false, false, false, true, true, "lyric", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "player", true, false, false, false, false, false, true, "lyric", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "player", true, false, false, false, false, true, false, "lyric", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "weather", true, false, false, false, false, true, true, "lyric", true));
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                "player-full", true, false, false, false, false, true, true, "lyric", true));
        assertFalse(sm.onCompactLyricTap(false, true, true));
        assertFalse(sm.isUserTakeoverWanted());

        // Displayed synced lyric on player-meta or player IS tappable and enters takeover.
        assertTrue(AutoCardTakeover.canTapCompactToEnter(
                AutoSurfaceFit.TARGET_PLAYER_META, true, false, false, false, false, true, true, "lyric", true));
        assertTrue(AutoCardTakeover.canTapCompactToEnter(
                "player", true, false, false, false, false, true, true, "lyric", true));
        assertTrue(sm.onCompactLyricTap(true, true, true));
        assertTrue(sm.isUserTakeoverWanted());
        assertTrue(sm.isEffectiveActive(true, true, true, false, true, true, true));
    }

    @Test public void unsyncedTrackAndPauseHoldAutoExitAndNextSyncedTrackAutoResumes() {
        AutoCardTakeover sm = new AutoCardTakeover();
        assertTrue(sm.onCompactLyricTap(true, true, true));
        assertTrue(sm.isEffectiveActive(true, true, true, false, true, true, true));

        // Song 2 has no synced lyrics: auto-exits, but userTakeoverWanted stays true.
        assertFalse(sm.isEffectiveActive(false, true, true, false, true, true, true));
        assertTrue(sm.isUserTakeoverWanted());

        // Intro / outro / pause-hold drops wantsLyrics(): auto-exits, userTakeoverWanted stays true.
        assertFalse(sm.isEffectiveActive(true, true, false, false, true, true, true));
        assertTrue(sm.isUserTakeoverWanted());

        // Song 3 has synced lyrics and enters vocal window: automatically resumes takeover!
        assertTrue(sm.isEffectiveActive(true, true, true, false, true, true, true));
    }

    @Test public void manualTapOnPlayerCardClearsIntentAndPreventsAutoResume() {
        AutoCardTakeover sm = new AutoCardTakeover();
        assertTrue(AutoCardTakeover.canTapToExit(AutoSurfaceFit.TARGET_PLAYER_CARD));
        assertFalse(AutoCardTakeover.canTapToExit(AutoSurfaceFit.TARGET_PLAYER_META));
        assertFalse(AutoCardTakeover.canTapToExit("player"));

        assertTrue(sm.onCompactLyricTap(true, true, true));
        assertTrue(sm.isEffectiveActive(true, true, true, false, true, true, true));

        assertTrue(sm.onCardCanvasTap());
        assertFalse(sm.isUserTakeoverWanted());
        assertFalse(sm.isEffectiveActive(true, true, true, false, true, true, true));

        // Next synced song must stay in normal compact mode after manual exit.
        assertFalse(sm.isEffectiveActive(true, true, true, false, true, true, true));
        // Redundant exit tap is a no-op.
        assertFalse(sm.onCardCanvasTap());
    }

    @Test public void weatherNonSpotifyCardFitRejectAndDisconnectStaySafe() {
        AutoCardTakeover sm = new AutoCardTakeover();
        assertTrue(sm.onCompactLyricTap(true, true, true));

        // Weather card visible: suppress card takeover without clearing user intent.
        assertFalse(sm.isEffectiveActive(true, true, true, true, true, true, true));
        assertTrue(sm.isUserTakeoverWanted());

        // Non-Spotify card in multi-card pager: untouched without clearing user intent.
        assertFalse(sm.isEffectiveActive(true, false, true, false, true, true, true));
        assertTrue(sm.isUserTakeoverWanted());

        // Card fit rejection: fail back to native card without clearing user intent.
        assertFalse(sm.isEffectiveActive(true, true, true, false, true, true, false));
        assertTrue(sm.isUserTakeoverWanted());

        // Returning to eligible Spotify card resumes cleanly.
        assertTrue(sm.isEffectiveActive(true, true, true, false, true, true, true));

        // AA disconnect clears session-scoped userTakeoverWanted.
        assertTrue(sm.onDisconnect());
        assertFalse(sm.isUserTakeoverWanted());
        assertFalse(sm.isEffectiveActive(true, true, true, false, true, true, true));
    }

    @Test public void failsClosedWhenDockOrCardBodyHookUnresolved() {
        AutoCardTakeover sm = new AutoCardTakeover();
        assertFalse(AutoCardTakeover.canTapCompactToEnter(
                AutoSurfaceFit.TARGET_PLAYER_META, true, false, false, false, false, true, true, "lyric", false));
        assertFalse(sm.onCompactLyricTap(true, false, true));
        assertFalse(sm.onCompactLyricTap(true, true, false));
        assertFalse(sm.isUserTakeoverWanted());

        // Even if wanted were set while installed, losing dock or card-body readiness deactivates immediately.
        assertTrue(sm.onCompactLyricTap(true, true, true));
        assertFalse(sm.isEffectiveActive(true, true, true, false, false, true, true));
        assertFalse(sm.isEffectiveActive(true, true, true, false, true, false, true));
    }

    @Test public void upstreamPriorityRewritePromotesMediaOnTakeoverWhileKeepingCallsAndNavHigher() throws Exception {
        FakeLiveData<Boolean> showRailWidget = new FakeLiveData<>(false); // Google setting OFF
        FakeLiveData<Boolean> activeCallInProgress = new FakeLiveData<>(false);
        FakeLiveData<Boolean> dashboardVisible = new FakeLiveData<>(true); // On Cielo dashboard
        FakeLiveData<Boolean> navTurnActive = new FakeLiveData<>(false);
        FakeLiveData<Boolean> activeCall = new FakeLiveData<>(false);
        FakeLiveData<Boolean> mediaPlayingNotFg = new FakeLiveData<>(true);

        FakeLiveData<Boolean> notShowRailWidget = new FakeLiveData<>(() -> !Boolean.TRUE.equals(showRailWidget.getValue()));
        List<Object> rules = new ArrayList<>();
        rules.add(new FakePair(notShowRailWidget, new FakeLiveData<>(FakeRailWidgetType.INACTIVE)));
        rules.add(new FakePair(activeCallInProgress, new FakeLiveData<>(FakeRailWidgetType.IN_CALL)));
        rules.add(new FakePair(dashboardVisible, new FakeLiveData<>(FakeRailWidgetType.INACTIVE)));
        rules.add(new FakePair(navTurnActive, new FakeLiveData<>(FakeRailWidgetType.NAVIGATION)));
        rules.add(new FakePair(activeCall, new FakeLiveData<>(FakeRailWidgetType.IN_CALL)));
        rules.add(new FakePair(mediaPlayingNotFg, new FakeLiveData<>(FakeRailWidgetType.MEDIA)));

        FakeLiveData<Boolean> notTakeoverDockLd = new FakeLiveData<>(Boolean.TRUE);
        Constructor<FakePair> pairCtor = FakePair.class.getDeclaredConstructor(Object.class, Object.class);
        Field[] pairFields = AndroidAutoResolver.identifyPairFields(FakePair.class, pairCtor);
        Method getVal = FakeLiveData.class.getDeclaredMethod("getValue");
        Method boolAnd = FakeLiveData.class.getDeclaredMethod("booleanAnd", FakeLiveData.class, FakeLiveData.class);
        Object inactiveEnum = AndroidAutoResolver.findInactiveEnumConstant(FakeRailWidgetType.class);
        Object mediaEnum = AndroidAutoResolver.findMediaEnumConstant(FakeRailWidgetType.class);
        assertSame(FakeRailWidgetType.INACTIVE, inactiveEnum);
        assertSame(FakeRailWidgetType.MEDIA, mediaEnum);

        List<Object> preemptionConds = new ArrayList<>();
        int wrapped = AutoCardTakeover.rewriteInactivePriorityRules(
                rules, FakePair.class, pairFields[0], pairFields[1], pairCtor,
                getVal, boolAnd, inactiveEnum, mediaEnum, notTakeoverDockLd, preemptionConds);
        assertEquals("Exactly rules 1 and 3 (INACTIVE) must be wrapped",
                AutoCardTakeover.REQUIRED_INACTIVE_RULES, wrapped);
        assertEquals("Must capture all 3 higher-priority IN_CALL/NAVIGATION conditions", 3, preemptionConds.size());
        Object[] preemptionArr = preemptionConds.toArray(new Object[0]);
        assertFalse(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));

        // Normal mode (notTakeoverDockLd = true): 100% stock Gearhead even when media plays.
        assertEquals(FakeRailWidgetType.INACTIVE, evaluatePriorityTable(rules));
        showRailWidget.setValue(true);
        assertEquals("Dashboard visible still suppresses widget in normal mode",
                FakeRailWidgetType.INACTIVE, evaluatePriorityTable(rules));

        // Takeover active (notTakeoverDockLd = false), even with Taskbar widgets OFF + dashboard visible:
        showRailWidget.setValue(false);
        notTakeoverDockLd.setValue(Boolean.FALSE);
        assertEquals("Media mini-player promotes into dock during takeover",
                FakeRailWidgetType.MEDIA, evaluatePriorityTable(rules));

        // Active turn-by-turn nav alert still outranks promoted media mini-player AND signals preemption.
        navTurnActive.setValue(true);
        assertEquals(FakeRailWidgetType.NAVIGATION, evaluatePriorityTable(rules));
        assertTrue(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));
        navTurnActive.setValue(false);
        assertFalse(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));
        assertEquals(FakeRailWidgetType.MEDIA, evaluatePriorityTable(rules));

        // Active phone call still outranks both nav and promoted media mini-player AND signals preemption.
        navTurnActive.setValue(true);
        activeCallInProgress.setValue(true);
        assertEquals(FakeRailWidgetType.IN_CALL, evaluatePriorityTable(rules));
        assertTrue(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));
        activeCallInProgress.setValue(false);
        navTurnActive.setValue(false);
        activeCall.setValue(true);
        assertEquals(FakeRailWidgetType.IN_CALL, evaluatePriorityTable(rules));
        assertTrue(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));
        activeCall.setValue(false);
        assertFalse(AutoCardTakeover.isAnyConditionTrue(preemptionArr, getVal));
        assertEquals(FakeRailWidgetType.MEDIA, evaluatePriorityTable(rules));

        // Exit takeover (notTakeoverDockLd = true): immediately restores stock Gearhead.
        notTakeoverDockLd.setValue(Boolean.TRUE);
        assertEquals(FakeRailWidgetType.INACTIVE, evaluatePriorityTable(rules));
    }

    @Test public void verticalRailFailClosedRenderGateBlocksStockVerticalAndAllowsHeroOrOverride() {
        // Horizontal dock always renders native RailWidgetUiState.
        assertTrue(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.HORIZONTAL, false, false, false, true));

        // Stock vertical rail (both flags false, not hero): MUST fail closed so card controls stay visible.
        assertFalse(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.VERTICAL, false, false, false, true));

        // Vertical rail with SystemUi__vertical_rail_widget_enabled=true: allowed.
        assertTrue(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.VERTICAL, true, false, false, true));

        // Vertical rail with SystemUi__vertical_rail_widget_enabled_all=true (e.g. AA Patch override): allowed.
        assertTrue(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.VERTICAL, false, true, false, true));

        // Vertical rail in Hero layout (isHeroLayout=true): allowed.
        assertTrue(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.VERTICAL, false, false, true, true));

        // Unobserved rail orientation or unresolved rail check: MUST fail closed.
        assertFalse(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.UNKNOWN, true, true, true, true));
        assertFalse(AutoCardTakeover.canDockRenderWidget(
                null, true, true, true, true));
        assertFalse(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.HORIZONTAL, true, true, true, false));
        assertFalse(AutoCardTakeover.canDockRenderWidget(
                AutoCardTakeover.RailOrientation.VERTICAL, true, true, true, false));
    }

    /**
     * Simulates AndroidX LiveData inside Gearhead's switchMap priority chain: a mapped condition
     * LiveData updates its cached value ONLY while actively observed by the switchMap chain, and
     * retains its last value (going stale) whenever an earlier rule short-circuits observation.
     */
    public static final class LazyObservedLiveData<T> {
        private final Supplier<T> source;
        private T cached;
        private boolean observed;

        LazyObservedLiveData(T initial) {
            this.source = null;
            this.cached = initial;
        }

        LazyObservedLiveData(Supplier<T> source, T initial) {
            this.source = source;
            this.cached = initial;
        }

        void setObserved(boolean active) {
            this.observed = active;
            if (active && source != null) cached = source.get();
        }

        void setValue(T v) { this.cached = v; }

        void notifySourceChanged() {
            if (observed && source != null) cached = source.get();
        }

        public Object getValue() { return cached; }

        @SuppressWarnings("unchecked")
        public static LazyObservedLiveData<Boolean> booleanAnd(
                LazyObservedLiveData<Boolean> a, LazyObservedLiveData<Boolean> b) {
            return new LazyObservedLiveData<>(
                    () -> Boolean.TRUE.equals(a.getValue()) && Boolean.TRUE.equals(b.getValue()),
                    Boolean.TRUE.equals(a.getValue()) && Boolean.TRUE.equals(b.getValue()));
        }
    }

    private static FakeRailWidgetType evalSwitchMapChain(List<Object> rules) {
        FakeRailWidgetType winner = null;
        for (Object raw : rules) {
            FakePair pair = (FakePair) raw;
            LazyObservedLiveData<?> cond = (LazyObservedLiveData<?>) pair.a;
            LazyObservedLiveData<?> val = (LazyObservedLiveData<?>) pair.b;
            if (winner == null) {
                cond.setObserved(true);
                if (Boolean.TRUE.equals(cond.getValue())) {
                    winner = (FakeRailWidgetType) val.getValue();
                }
            } else {
                // Earlier rule matched: switchMap unsubscribes all downstream rules!
                cond.setObserved(false);
            }
        }
        return winner;
    }

    @Test public void splitGateResumesAfterCallOrNavUnderLazySwitchMapObservation() throws Exception {
        final boolean[] showWidget = {false};
        final boolean[] dashboard = {true};
        final boolean[] callInProgress = {false};
        final boolean[] navOngoing = {false};
        final boolean[] callActive = {false};

        LazyObservedLiveData<Boolean> notShowWidget = new LazyObservedLiveData<>(() -> !showWidget[0], true);
        LazyObservedLiveData<Boolean> callInProgLd = new LazyObservedLiveData<>(() -> callInProgress[0], false);
        LazyObservedLiveData<Boolean> dashboardLd = new LazyObservedLiveData<>(() -> dashboard[0], true);
        LazyObservedLiveData<Boolean> navLd = new LazyObservedLiveData<>(() -> navOngoing[0], false);
        LazyObservedLiveData<Boolean> callLd = new LazyObservedLiveData<>(() -> callActive[0], false);
        LazyObservedLiveData<Boolean> mediaLd = new LazyObservedLiveData<>(true);

        List<Object> rules = new ArrayList<>();
        rules.add(new FakePair(notShowWidget, new LazyObservedLiveData<>(FakeRailWidgetType.INACTIVE)));
        rules.add(new FakePair(callInProgLd, new LazyObservedLiveData<>(FakeRailWidgetType.IN_CALL)));
        rules.add(new FakePair(dashboardLd, new LazyObservedLiveData<>(FakeRailWidgetType.INACTIVE)));
        rules.add(new FakePair(navLd, new LazyObservedLiveData<>(FakeRailWidgetType.NAVIGATION)));
        rules.add(new FakePair(callLd, new LazyObservedLiveData<>(FakeRailWidgetType.IN_CALL)));
        rules.add(new FakePair(mediaLd, new LazyObservedLiveData<>(FakeRailWidgetType.MEDIA)));

        LazyObservedLiveData<Boolean> notTakeoverDockLd = new LazyObservedLiveData<>(Boolean.TRUE);
        Constructor<FakePair> pairCtor = FakePair.class.getDeclaredConstructor(Object.class, Object.class);
        Field[] pairFields = AndroidAutoResolver.identifyPairFields(FakePair.class, pairCtor);
        Method getVal = LazyObservedLiveData.class.getDeclaredMethod("getValue");
        Method boolAnd = LazyObservedLiveData.class.getDeclaredMethod(
                "booleanAnd", LazyObservedLiveData.class, LazyObservedLiveData.class);
        List<Object> preemptionList = new ArrayList<>();
        int wrapped = AutoCardTakeover.rewriteInactivePriorityRules(
                rules, FakePair.class, pairFields[0], pairFields[1], pairCtor, getVal, boolAnd,
                FakeRailWidgetType.INACTIVE, FakeRailWidgetType.MEDIA, notTakeoverDockLd, preemptionList);
        assertEquals(2, wrapped);
        Object[] preemption = preemptionList.toArray(new Object[0]);

        Runnable syncChain = () -> {
            notShowWidget.notifySourceChanged();
            dashboardLd.notifySourceChanged();
            callInProgLd.notifySourceChanged();
            navLd.notifySourceChanged();
            callLd.notifySourceChanged();
            evalSwitchMapChain(rules);
        };

        // Scenario 1: stale `true` on navLd BEFORE the user's first tap (unobserved while notTakeoverDockLd=true).
        showWidget[0] = false; dashboard[0] = true; navOngoing[0] = true;
        navLd.setObserved(true); // simulate earlier observation recording true
        navLd.setObserved(false); // now unobserved because rule 1 (INACTIVE) matches
        navOngoing[0] = false; // real nav ended while unobserved -> navLd is STALE true!
        evalSwitchMapChain(rules);
        assertTrue("Condition is stale true while unobserved",
                AutoCardTakeover.isAnyConditionTrue(preemption, getVal));

        // Tapping compact lyric uses base dockGateLive (NOT preemption) -> succeeds, promotes dock,
        // wakes switchMap observers, and clears stale true -> full-card takeover activates!
        AutoCardTakeover sm = new AutoCardTakeover();
        assertTrue(sm.onCompactLyricTap(true, true, true));
        boolean dockPromo = sm.isEffectiveActive(true, true, true, false, true, true, true);
        assertTrue(dockPromo);
        notTakeoverDockLd.setValue(Boolean.FALSE);
        assertEquals(FakeRailWidgetType.MEDIA, evalSwitchMapChain(rules));
        assertFalse("Waking switchMap cleared stale preemption",
                AutoCardTakeover.isAnyConditionTrue(preemption, getVal));
        assertTrue(dockPromo && !AutoCardTakeover.isAnyConditionTrue(preemption, getVal));

        // Scenario 2..5: widgets on/off x dashboard on/off with nav or call preemption and auto-resume.
        boolean[][] matrix = {
                {true, true, false},   // widgets ON, dashboard ON, nav
                {false, true, false},  // widgets OFF, dashboard ON, nav
                {false, false, true},  // widgets OFF, dashboard OFF, call
                {true, false, true},   // widgets ON, dashboard OFF, call
        };
        for (boolean[] row : matrix) {
            showWidget[0] = row[0];
            dashboard[0] = row[1];
            boolean isCall = row[2];
            navOngoing[0] = false;
            callInProgress[0] = false;
            callActive[0] = false;
            syncChain.run();
            assertEquals(FakeRailWidgetType.MEDIA, evalSwitchMapChain(rules));
            assertFalse(AutoCardTakeover.isAnyConditionTrue(preemption, getVal));

            // Preemption starts: dock shows CALL/NAV, card pauses, dockPromotion STAYS true so
            // notTakeoverDockLd remains FALSE and the switchMap chain keeps observing call/nav!
            if (isCall) callActive[0] = true; else navOngoing[0] = true;
            syncChain.run();
            assertEquals(isCall ? FakeRailWidgetType.IN_CALL : FakeRailWidgetType.NAVIGATION,
                    evalSwitchMapChain(rules));
            assertTrue(AutoCardTakeover.isAnyConditionTrue(preemption, getVal));
            boolean cardDuringPreempt = sm.isEffectiveActive(true, true, true, false, true, true, true)
                    && !AutoCardTakeover.isAnyConditionTrue(preemption, getVal);
            assertFalse("Card must pause during call/nav", cardDuringPreempt);

            // Preemption ends: because notTakeoverDockLd stayed FALSE, switchMap still observes
            // the condition, updates it to false, and both card takeover and dock MEDIA resume!
            if (isCall) callActive[0] = false; else navOngoing[0] = false;
            syncChain.run();
            assertEquals(FakeRailWidgetType.MEDIA, evalSwitchMapChain(rules));
            assertFalse("Preemption must clear immediately without getting stuck",
                    AutoCardTakeover.isAnyConditionTrue(preemption, getVal));
            boolean cardAfterPreempt = sm.isEffectiveActive(true, true, true, false, true, true, true)
                    && !AutoCardTakeover.isAnyConditionTrue(preemption, getVal);
            assertTrue("Card takeover must auto-resume after call/nav ends", cardAfterPreempt);
        }
    }

    @Test public void midWordBreakRejectsLatinAndHangulSplitsButAllowsSpacesHyphensAndCjk() {
        // Latin / French words must not split mid-word when scaling up on narrow tall cards.
        assertTrue(AutoLyricsView.isMidWordBreak("Et laisse-moi seule", 8));   // "laiss|e"
        assertTrue(AutoLyricsView.isMidWordBreak("Laisse-nous tomber", 9));    // "no|us"
        assertFalse(AutoLyricsView.isMidWordBreak("Et laisse-moi seule", 3));  // "Et |laisse"
        assertFalse(AutoLyricsView.isMidWordBreak("Laisse-nous tomber", 7));   // "Laisse-|nous"
        assertFalse(AutoLyricsView.isMidWordBreak("Laisse-nous tomber", 12));  // "Laisse-nous |tomber"

        // Hangul words stay intact; Japanese/Chinese characters may wrap cleanly.
        assertTrue(AutoLyricsView.isMidWordBreak("사랑해요 너를", 2));          // "사랑|해요"
        assertFalse(AutoLyricsView.isMidWordBreak("사랑해요 너를", 5));         // "사랑해요 |너를"
        assertFalse(AutoLyricsView.isMidWordBreak("君の名前を呼ぶ", 3));         // CJK char wrap OK
    }
}
