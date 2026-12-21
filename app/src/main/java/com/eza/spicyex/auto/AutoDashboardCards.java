package com.eza.spicyex.auto;

import java.util.ArrayList;
import java.util.List;

/** Removes only the discovered suggestion singleton from a transient layout list. */
final class AutoDashboardCards {
    static List<?> withoutSuggestion(List<?> cards, Object suggestion) {
        if (suggestion == null) return cards;
        boolean found = false;
        for (Object card : cards) if (card == suggestion) { found = true; break; }
        if (!found) return cards;
        List<Object> filtered = new ArrayList<>(cards.size());
        for (Object card : cards) if (card != suggestion) filtered.add(card);
        return filtered;
    }

    /** True for a non-empty list whose every element is a dashboard card. */
    static boolean isCardList(List<?> cards, Class<?> cardType) {
        if (cards == null || cards.isEmpty() || cardType == null) return false;
        for (Object card : cards) if (!cardType.isInstance(card)) return false;
        return true;
    }
}
