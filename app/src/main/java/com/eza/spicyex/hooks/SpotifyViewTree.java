package com.eza.spicyex.hooks;

import static com.eza.spicyex.lyrics.LyricUtils.isBlank;

import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class SpotifyViewTree {
    private SpotifyViewTree() {}

    static View firstNamed(View root, String entryName) {
        if (isBlank(entryName)) return null;
        return first(root, view -> entryName.equals(resourceEntryName(view)));
    }

    static List<View> allNamed(View root, String entryName) {
        List<View> matches = new ArrayList<>();
        if (isBlank(entryName)) return matches;
        forEach(root, view -> {
            if (entryName.equals(resourceEntryName(view))) matches.add(view);
        });
        return matches;
    }

    static String resourceEntryName(View view) {
        int id = view.getId();
        if (id == View.NO_ID) return "";
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return "";
        }
    }

    static void forEach(View root, Consumer<View> visit) {
        first(root, view -> {
            visit.accept(view);
            return false;
        });
    }

    /** Visits the root and then its descendants in breadth-first child order. */
    static View first(View root, Predicate<View> match) {
        if (root == null) return null;
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            View view = queue.removeFirst();
            if (match.test(view)) return view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.addLast(group.getChildAt(i));
            }
        }
        return null;
    }
}
