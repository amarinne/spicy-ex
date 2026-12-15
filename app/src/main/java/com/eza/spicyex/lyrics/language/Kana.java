package com.eza.spicyex.lyrics.language;

/** Katakana-to-hiragana conversion, the single rule every Japanese reading path shares. */
public final class Kana {
    private Kana() {
    }

    /** Hiragana form of one katakana character; every other character is returned unchanged. */
    public static char hiragana(char c) {
        return c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c;
    }

    public static String toHiragana(String text) {
        if (text == null || text.isEmpty()) return "";
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 'ァ' && c <= 'ヶ') {
                char[] out = text.toCharArray();
                out[i] = (char) (c - 0x60);
                for (int j = i + 1; j < len; j++) out[j] = hiragana(out[j]);
                return new String(out);
            }
        }
        return text;
    }
}
