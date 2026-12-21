package com.eza.spicyex.auto;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * Tracks live Android Auto dashboard media models and binds each compact composable subtree to its
 * owning model so multi-card Cielo pagers never let adjacent non-Spotify cards clobber Spotify.
 */
final class AutoMediaModels {
    private static final Object NULL_OWNER = new Object();

    private static final class Entry {
        final WeakReference<Object> modelRef;
        boolean selected;
        long lastSeenSeq;
        long lastSelectedSeq;

        Entry(Object model) {
            this.modelRef = new WeakReference<>(model);
        }
    }

    private static final class Snapshot {
        final Object model;
        final boolean selected;
        final long lastSelectedSeq;

        Snapshot(Object model, boolean selected, long lastSelectedSeq) {
            this.model = model;
            this.selected = selected;
            this.lastSelectedSeq = lastSelectedSeq;
        }
    }

    private final Object lock = new Object();
    private final List<Entry> entries = new ArrayList<>();
    private final WeakHashMap<Object, WeakReference<Object>> scopeOwners = new WeakHashMap<>();
    private final WeakHashMap<Object, WeakReference<Object>> interactionOwners = new WeakHashMap<>();
    private final ThreadLocal<Deque<Object>> compositionStack = new ThreadLocal<>();
    private long sequence;

    /** Push the card's media model for the duration of {@code mediaComposeEntry}. */
    void onComposeEnter(Object model, boolean selected, Object scope) {
        pushStack(model);
        if (model == null) return;
        synchronized (lock) {
            Entry entry = findOrCreateLocked(model);
            entry.selected = selected;
            entry.lastSeenSeq = ++sequence;
            if (selected) entry.lastSelectedSeq = entry.lastSeenSeq;
            if (scope != null) scopeOwners.put(scope, entry.modelRef);
        }
    }

    /** Balanced exit for {@link #onComposeEnter}. */
    void onComposeExit() {
        popStack();
    }

    /** Propagate a resolved child card owner to nested lambdas (such as artwork crossfade). */
    void pushNestedOwner(Object owner) {
        pushStack(owner);
    }

    /** Balanced exit for {@link #pushNestedOwner}. */
    void popNestedOwner() {
        popStack();
    }

    /**
     * Resolve and remember the media model that owns a compact child composable.
     *
     * <p>During composition under {@code mediaComposeEntry}, the active stack supplies the exact
     * card model and binds {@code scope} and {@code interaction}. On later partial recompositions
     * outside {@code mediaComposeEntry}, those bindings recover the same card owner. Single-card
     * hosts fall back to the sole live model; multi-card pagers fail closed on unbound cards.
     */
    Object bindChild(Object scope, Object interaction) {
        Object active = peekStack();
        synchronized (lock) {
            if (active != null) {
                WeakReference<Object> ref = findOrCreateLocked(active).modelRef;
                if (scope != null) scopeOwners.put(scope, ref);
                if (interaction != null) interactionOwners.put(interaction, ref);
                return active;
            }
            Object owner = resolveRefLocked(scopeOwners, scope);
            if (owner == null) owner = resolveRefLocked(interactionOwners, interaction);
            if (owner != null) {
                WeakReference<Object> ref = findOrCreateLocked(owner).modelRef;
                if (scope != null) scopeOwners.put(scope, ref);
                if (interaction != null) interactionOwners.put(interaction, ref);
                return owner;
            }
            pruneLocked();
            if (entries.size() == 1) {
                Object sole = entries.get(0).modelRef.get();
                if (sole != null) {
                    WeakReference<Object> ref = entries.get(0).modelRef;
                    if (scope != null) scopeOwners.put(scope, ref);
                    if (interaction != null) interactionOwners.put(interaction, ref);
                    return sole;
                }
            }
            return null;
        }
    }

    /** True only when this specific compact media card belongs to Spotify. */
    boolean isCardSpotify(Object scope, Object interaction, Predicate<Object> isSpotifyModel) {
        Object owner = bindChild(scope, interaction);
        return owner != null && isSpotifyModel.test(owner);
    }

    /**
     * Global Spotify session check for polling, weather takeover, and full-player takeover.
     *
     * <p>On single-card hosts, checks the sole media model directly. On multi-card pagers, returns
     * true when the currently selected pager card is Spotify, or while Spotify is actively playing
     * and still present in the pager so swiping across non-Spotify cards does not drop takeover or
     * flicker when returning to Spotify.
     */
    boolean isSpotifySelected(Predicate<Object> isSpotifyModel, boolean spotifyPlaying) {
        List<Snapshot> snapshot;
        synchronized (lock) {
            pruneLocked();
            if (entries.isEmpty()) return false;
            snapshot = new ArrayList<>(entries.size());
            for (Entry entry : entries) {
                Object model = entry.modelRef.get();
                if (model != null) {
                    snapshot.add(new Snapshot(model, entry.selected, entry.lastSelectedSeq));
                }
            }
        }
        if (snapshot.isEmpty()) return false;
        if (snapshot.size() == 1) {
            return isSpotifyModel.test(snapshot.get(0).model);
        }
        Snapshot bestSelected = null;
        for (Snapshot item : snapshot) {
            if (!item.selected) continue;
            if (bestSelected == null || item.lastSelectedSeq >= bestSelected.lastSelectedSeq) {
                bestSelected = item;
            }
        }
        if (bestSelected != null && isSpotifyModel.test(bestSelected.model)) {
            return true;
        }
        if (spotifyPlaying) {
            for (Snapshot item : snapshot) {
                if (isSpotifyModel.test(item.model)) return true;
            }
        }
        return false;
    }

    int liveModelCount() {
        synchronized (lock) {
            pruneLocked();
            return entries.size();
        }
    }

    void prune() {
        synchronized (lock) {
            pruneLocked();
        }
    }

    private void pushStack(Object owner) {
        Deque<Object> stack = compositionStack.get();
        if (stack == null) {
            stack = new ArrayDeque<>(4);
            compositionStack.set(stack);
        }
        stack.push(owner == null ? NULL_OWNER : owner);
    }

    private void popStack() {
        Deque<Object> stack = compositionStack.get();
        if (stack == null) return;
        if (!stack.isEmpty()) stack.pop();
        if (stack.isEmpty()) compositionStack.remove();
    }

    private Object peekStack() {
        Deque<Object> stack = compositionStack.get();
        if (stack == null || stack.isEmpty()) return null;
        Object top = stack.peek();
        return top == NULL_OWNER ? null : top;
    }

    private Entry findOrCreateLocked(Object model) {
        Entry found = null;
        Iterator<Entry> it = entries.iterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            Object candidate = entry.modelRef.get();
            if (candidate == null) {
                it.remove();
            } else if (candidate == model) {
                found = entry;
            }
        }
        if (found == null) {
            found = new Entry(model);
            entries.add(found);
        }
        return found;
    }

    private void pruneLocked() {
        Iterator<Entry> it = entries.iterator();
        while (it.hasNext()) {
            if (it.next().modelRef.get() == null) it.remove();
        }
    }

    private static Object resolveRefLocked(WeakHashMap<Object, WeakReference<Object>> map, Object key) {
        if (key == null) return null;
        WeakReference<Object> ref = map.get(key);
        return ref == null ? null : ref.get();
    }
}
