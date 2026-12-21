package com.eza.spicyex.lyrics.render;

import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Renderer-owned mount and animation state for one applied syllable/word. */
public final class SyllableRenderState {
    public View view;
    public View motionView;
    /** Further views that move with {@link #motionView}: the other line-break units of a
     *  segment that flows across lines. */
    public List<View> followerMotionViews = Collections.emptyList();
    public View containerView;
    public boolean motionOwner;
    public SpicyAnimatedTextView textView;
    public final List<SpicyAnimatedTextView> romanizedTextViews = new ArrayList<>();
    public final List<AnimatedLetterState> letters = new ArrayList<>();
    /**
     * F6: this segment's motion constants. Scoped per segment — never global — so renderers
     * with different Apple configurations (now-playing card off, artwork overlay on,
     * fullscreen either) keep each other's spring identity and velocity.
     */
    public boolean appleMotion;
    public Spring scaleSpring;
    public Spring ySpring;
    public Spring glowSpring;
    public Spring localScaleSpring;
    public Spring localYSpring;
    boolean emphasisCached;
    String emphasisText;
    long emphasisStartMs;
    long emphasisEndMs;
    boolean emphasisLastWord;
    LyricEmphasis.Params cachedEmphasis;

    public void clear() {
        view = null;
        motionView = null;
        followerMotionViews = Collections.emptyList();
        containerView = null;
        motionOwner = false;
        textView = null;
        romanizedTextViews.clear();
        scaleSpring = null;
        ySpring = null;
        glowSpring = null;
        localScaleSpring = null;
        localYSpring = null;
        for (AnimatedLetterState letter : letters) {
            if (letter == null) continue;
            letter.view = null;
            letter.scaleSpring = null;
            letter.ySpring = null;
            letter.glowSpring = null;
        }
        letters.clear();
    }
}
