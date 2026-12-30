package com.eza.spicyex.auto;

import android.os.Bundle;

/**
 * Remembers the row key of the current host state.
 *
 * <p>One refresh asks for the key about a dozen times, and each answer decodes the whole lyric row.
 * A published state is never mutated, so its identity and the row playback has reached decide the
 * key. A changed state arrives as another {@link Bundle}.
 */
final class AutoStateKeys {
    private static final class Entry {
        final Bundle state;
        final boolean nextRowDue;
        final String key;
        Entry(Bundle state, boolean nextRowDue, String key) {
            this.state = state; this.nextRowDue = nextRowDue; this.key = key;
        }
    }

    private volatile Entry last;

    String of(Bundle state) {
        if (state == null) return "";
        boolean due = AutoLyricsView.nextRowDue(state);
        Entry entry = last;
        if (entry == null || entry.state != state || entry.nextRowDue != due) {
            entry = new Entry(state, due, AutoLyricsView.sampleKey(state, due));
            last = entry;
        }
        return entry.key;
    }
}
