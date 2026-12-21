package com.eza.spicyex.lyrics.language.mandarin;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Layers 2 and 3 of Mandarin eza式 revision 3: tone sandhi and the written tone of tone 4.
 *
 * <p>Policy {@code eza-2026-11-15.3}. Layer 2 reads only the layer-1 contract and emits digits
 * 1-4 plus 0 (neutral, no mark), 6 (neutral grave) and 7 (neutral hook). Layer 3 needs the whole
 * line's adjacency, so it cannot run inside a token renderer. Neither layer changes letters,
 * chooses readings, or writes marks.
 *
 * <p>Input contract: 一 is {@code yi1}, 不 is {@code bu4}, and a neutral syllable carries its real
 * tone when the data has one with the same letters.
 */
public final class MandarinSandhi {
    public static final String REVISION = "eza-2026-11-15.3";

    /** 1-4 are surface tones; 0 is a neutral with no mark, 6 a neutral grave, 7 a neutral hook. */
    public static final int NEUTRAL = 0;
    public static final int NEUTRAL_GRAVE = 6;
    public static final int NEUTRAL_HOOK = 7;

    private static final String HAN_NUMERALS = "〇零一二三四五六七八九十百千万萬亿億两兩";
    /** Structural particles keep an identical-character 不 out of the reduplicated-verb pattern (得不得了). */
    private static final String PARTICLE_CHARACTERS = "得的地了着著过過吗嗎吧呢啦哇呀嘛啊";
    private static final String PRONOUNS = "我你";

    private MandarinSandhi() {
    }

    /**
     * Fused Layers 2-4 renderer for {@link MandarinEza#render(MandarinReadingLine, boolean)}:
     * avoids intermediate {@code List<List<String>>}, {@code Slot}, and {@code letters + digit}
     * String allocations while remaining bit-exact with {@code render(line, surfaceAndRealize(line), tones)}.
     */
    static String renderEza(MandarinReadingLine line, boolean tones) {
        assertInput(line);
        List<MandarinToken> tokens = line.tokens();
        int count = tokens.size();
        if (count == 1) {
            MandarinToken only = tokens.get(0);
            if ("han".equals(only.kind()) && only.syllables().size() == 1) {
                MandarinSyllable s = only.syllables().get(0);
                if (s.isUnavailable()) return "?";
                int t;
                if (s.neutral()) {
                    t = NEUTRAL;
                } else {
                    int rt = s.tone();
                    t = (rt >= 0 && rt <= 7) ? rt : digit(s.letters() + rt);
                    if (t == 5) t = NEUTRAL;
                }
                return MandarinSpelling.spell(s.letters(), t, tones);
            }
        }
        StringBuilder out = new StringBuilder(Math.max(16, line.text().length() * 4));
        List<MandarinToken> run = new ArrayList<>();
        boolean previousHan = false;
        boolean needNfcCheck = false;

        for (int index = 0; index < count; index++) {
            MandarinToken token = tokens.get(index);
            if (!"han".equals(token.kind())) {
                if (!run.isEmpty()) {
                    renderRun(run, tones, out, previousHan);
                    run.clear();
                    previousHan = true;
                }
                String txt = token.text();
                out.append(txt);
                if (!needNfcCheck && MandarinEza.hasNonAscii(txt)) needNfcCheck = true;
                previousHan = false;
                continue;
            }
            if (unavailable(token)) {
                if (!run.isEmpty()) {
                    renderRun(run, tones, out, previousHan);
                    run.clear();
                    previousHan = true;
                }
                if (previousHan) out.append(' ');
                previousHan = true;
                List<MandarinSyllable> syls = token.syllables();
                for (int at = 0, sn = syls.size(); at < sn; at++) {
                    if (at > 0) out.append(' ');
                    MandarinSyllable s = syls.get(at);
                    if (s.isUnavailable()) {
                        out.append('?');
                    } else {
                        out.append(MandarinSpelling.spell(s.letters(), s.digit(), tones));
                    }
                }
                continue;
            }
            run.add(token);
        }
        if (!run.isEmpty()) {
            renderRun(run, tones, out, previousHan);
        }
        String result = out.toString();
        if (!needNfcCheck) return result;
        return Normalizer.isNormalized(result, Normalizer.Form.NFC)
                ? result : Normalizer.normalize(result, Normalizer.Form.NFC);
    }

    private static void renderRun(List<MandarinToken> run, boolean tones,
                                  StringBuilder out, boolean previousHan) {
        Domain domain = computeDomain(run);
        int[] surface = domain.surface;
        String[] letters = domain.letters;
        // Apply layer 3 (realizeNeutralTones) across contiguous valid-digit sub-runs.
        int n = surface.length;
        int start = 0;
        while (start < n) {
            if (surface[start] < 0 || surface[start] > 7) {
                start++;
                continue;
            }
            int end = start + 1;
            while (end < n && surface[end] >= 0 && surface[end] <= 7) end++;
            realizeRangeInPlace(surface, start, end);
            start = end;
        }
        if (previousHan) out.append(' ');
        for (int i = 0; i < n; i++) {
            if (i > 0) out.append(' ');
            out.append(MandarinSpelling.spell(letters[i], surface[i], tones));
        }
    }

    private static void realizeRangeInPlace(int[] tones, int start, int end) {
        int len = end - start;
        if (len <= 0) return;
        for (int i = start; i < end; i++) {
            if (tones[i] == 5) tones[i] = NEUTRAL;
        }
        if (len == 1) return;
        int prevBase = tones[start];
        for (int i = start; i + 1 < end; i++) {
            int nextBase = tones[i + 1];
            if (prevBase == 4) {
                if (nextBase == 4) {
                    tones[i] = 1;
                } else if (nextBase == NEUTRAL || nextBase == NEUTRAL_GRAVE || nextBase == NEUTRAL_HOOK) {
                    tones[i] = 1;
                    tones[i + 1] = NEUTRAL_GRAVE;
                }
            }
            prevBase = nextBase;
        }
    }

    /**
     * Layer 2 over one line. The result stays aligned to the line's tokens; {@code null} marks a
     * non-Han or unavailable token.
     */
    public static List<List<String>> surface(MandarinReadingLine line) {
        assertInput(line);
        List<MandarinToken> tokens = line.tokens();
        int count = tokens.size();
        List<List<String>> out = new ArrayList<>(Collections.nCopies(count, (List<String>) null));
        List<MandarinToken> run = new ArrayList<>();
        int[] indices = new int[count];
        int runCount = 0;
        for (int index = 0; index < count; index++) {
            MandarinToken token = tokens.get(index);
            if (!"han".equals(token.kind()) || unavailable(token)) {
                if (runCount > 0) {
                    flush(run, indices, out);
                    runCount = 0;
                }
                continue;
            }
            run.add(token);
            indices[runCount++] = index;
        }
        if (runCount > 0) flush(run, indices, out);
        return out;
    }

    /** Layer 3 over the whole line: tone 4 before tone 4 or a neutral is written flat. */
    public static List<List<String>> realize(List<List<String>> surface) {
        if (surface == null) return null;
        List<List<String>> out = new ArrayList<>(surface.size());
        for (List<String> own : surface) out.add(own == null ? null : new ArrayList<>(own));
        List<Slot> run = new ArrayList<>();
        for (int token = 0; token < out.size(); token++) {
            List<String> own = out.get(token);
            if (own == null) {
                flushRealize(run, out);
                continue;
            }
            for (int at = 0; at < own.size(); at++) {
                String syllable = own.get(at);
                int digit = syllable == null ? -1 : digit(syllable);
                if (digit < 0 || digit > 7) {
                    flushRealize(run, out);
                    continue;
                }
                run.add(new Slot(token, at, letters(syllable), digit));
            }
        }
        flushRealize(run, out);
        return out;
    }

    /** Layer 2 and layer 3 together, the input layer 4 spells. */
    public static List<List<String>> surfaceAndRealize(MandarinReadingLine line) {
        return realize(surface(line));
    }

    /** Layer 2 rejects a line that did not come out of layer 1 in revision-3 form. */
    public static void assertInput(MandarinReadingLine line) {
        List<MandarinToken> tokens = line.tokens();
        for (int t = 0, tn = tokens.size(); t < tn; t++) {
            MandarinToken token = tokens.get(t);
            if (!"han".equals(token.kind())) continue;
            String text = token.text();
            List<MandarinSyllable> syls = token.syllables();
            int sylCount = syls.size();
            int textLen = text.length();
            for (int at = 0, pos = 0; at < sylCount && pos < textLen; at++) {
                int cp = text.codePointAt(pos);
                pos += Character.charCount(cp);
                MandarinSyllable syllable = syls.get(at);
                if (syllable.isUnavailable()) continue;
                if (cp == '一'
                        && (!"yi".equals(syllable.letters()) || syllable.tone() != 1 || syllable.neutral())) {
                    throw new IllegalArgumentException("Layer 2 input: 一 must be yi1, got "
                            + syllable.numbered() + (syllable.neutral() ? " N" : "") + ".");
                }
                if (cp == '不'
                        && (!"bu".equals(syllable.letters()) || syllable.tone() != 4 || syllable.neutral())) {
                    throw new IllegalArgumentException("Layer 2 input: 不 must be bu4, got "
                            + syllable.numbered() + (syllable.neutral() ? " N" : "") + ".");
                }
                if (syllable.neutral() && syllable.tone() == 5 && syllable.alternatives() != null) {
                    boolean full = false;
                    List<String> alts = syllable.alternatives();
                    String sylLetters = syllable.letters();
                    for (int k = 0, an = alts.size(); k < an; k++) {
                        String alternative = alts.get(k);
                        int tone = digit(alternative);
                        if (tone >= 1 && tone <= 4 && lettersEquals(alternative, sylLetters)) {
                            full = true;
                            break;
                        }
                    }
                    if (full) {
                        throw new IllegalArgumentException("Layer 2 input: neutral "
                                + syllable.letters() + " must carry its real tone.");
                    }
                }
            }
        }
    }

    private static boolean lettersEquals(String numbered, String expectedLetters) {
        int len = numbered.length();
        if (len == 0) return expectedLetters.isEmpty();
        char last = numbered.charAt(len - 1);
        int lettersLen = (last >= '0' && last <= '7') ? len - 1 : len;
        return expectedLetters.length() == lettersLen
                && numbered.regionMatches(0, expectedLetters, 0, lettersLen);
    }

    // ---------------------------------------------------------------- layer 2 internals

    private static void flush(List<MandarinToken> run, int[] indices, List<List<String>> out) {
        if (run.isEmpty()) return;
        Domain domain = computeDomain(run);
        int offset = 0;
        for (int index = 0, rn = run.size(); index < rn; index++) {
            int size = run.get(index).syllables().size();
            ArrayList<String> tokenOut = new ArrayList<>(size);
            for (int k = 0; k < size; k++) {
                tokenOut.add(domain.letters[offset + k] + domain.surface[offset + k]);
            }
            out.set(indices[index], tokenOut);
            offset += size;
        }
        run.clear();
    }

    private static boolean unavailable(MandarinToken token) {
        List<MandarinSyllable> syls = token.syllables();
        for (int i = 0, n = syls.size(); i < n; i++) {
            if (syls.get(i).isUnavailable()) return true;
        }
        return false;
    }

    /** One maximal run of adjacent Han tokens with a reading for every character. */
    private static Domain computeDomain(List<MandarinToken> tokens) {
        int tokenCount = tokens.size();
        int count = 0;
        for (int i = 0; i < tokenCount; i++) count += tokens.get(i).syllables().size();
        int[] charCps = new int[count];
        int[] tokenOf = new int[count];
        int[] tokenStart = new int[count];
        String[] letters = new String[count];
        int[] realTone = new int[count];
        boolean[] neutral = new boolean[count];
        boolean[] alwaysNeutral = new boolean[count];
        int[] surface = new int[count];

        int at = 0;
        for (int index = 0; index < tokenCount; index++) {
            MandarinToken token = tokens.get(index);
            String text = token.text();
            int textLen = text.length();
            int pos = 0;
            List<MandarinSyllable> syls = token.syllables();
            int runTokenStart = at;
            for (int offset = 0, sn = syls.size(); offset < sn; offset++) {
                MandarinSyllable syllable = syls.get(offset);
                int cp = -1;
                if (pos < textLen) {
                    cp = text.codePointAt(pos);
                    pos += Character.charCount(cp);
                }
                charCps[at] = cp;
                tokenOf[at] = index;
                tokenStart[at] = runTokenStart;
                String l = syllable.letters();
                int rt = syllable.tone();
                boolean n = syllable.neutral();
                letters[at] = l;
                realTone[at] = rt;
                neutral[at] = n;
                alwaysNeutral[at] = syllable.alwaysNeutral();
                if (n) {
                    surface[at] = NEUTRAL;
                } else {
                    surface[at] = (rt >= 0 && rt <= 7) ? rt : digit(l + rt);
                }
                at++;
            }
        }

        Domain domain = new Domain(tokens, charCps, tokenOf, tokenStart,
                letters, realTone, neutral, alwaysNeutral, surface);
        applyBuYi(domain);

        // A tone 3 before a neutral whose real tone is 3 rises unless the word is always neutral.
        boolean[] lowered = new boolean[count];
        for (int index = 0; index + 1 < count; index++) {
            if (surface[index] != 3 || !neutral[index + 1] || realTone[index + 1] != 3
                    || alwaysNeutral[index + 1]) continue;
            surface[index] = 2;
            lowered[index] = true;
        }

        // Maximal runs of third tones cross token boundaries.
        for (int start = 0; start < count; ) {
            if (surface[start] != 3) {
                start++;
                continue;
            }
            int end = start;
            while (end < count && surface[end] == 3) end++;
            lowerRun(domain, lowered, start, end);
            start = end;
        }

        for (int index = 0; index < count; index++) {
            if (surface[index] != NEUTRAL) continue;
            surface[index] = neutralMark(domain, index, lowered);
        }

        return domain;
    }

    private static void applyBuYi(Domain domain) {
        int[] cps = domain.charCps;
        for (int index = 0; index < cps.length; index++) {
            int cp = cps[index];
            if (cp == '一') {
                if (keepsYiTone(domain, index)) continue;
                if (isNeutralYi(domain, index) || isVerbMeasure(domain, index)) {
                    domain.surface[index] = NEUTRAL;
                    continue;
                }
                int next = effectiveTone(domain, index + 1);
                if (next == 4) domain.surface[index] = 2;
                else if (next >= 1 && next <= 3) domain.surface[index] = 4;
                continue;
            }
            if (cp != '不') continue;
            if (isNeutralBu(domain, index)) {
                domain.surface[index] = NEUTRAL;
                continue;
            }
            int next = effectiveTone(domain, index + 1);
            if (next == 4) domain.surface[index] = 2;
        }
    }

    /** The tone a following neutral contributes: its real tone, never its neutral surface. */
    private static int effectiveTone(Domain domain, int index) {
        if (index >= domain.surface.length) return -1;
        return domain.neutral[index] ? domain.realTone[index] : domain.surface[index];
    }

    /** A verb token: jieba folds every verb subclass under {@code v}. */
    private static boolean isVerb(MandarinToken token) {
        return token != null && token.tag() != null && token.tag().startsWith("v");
    }

    /** 一 keeps tone 1 as an ordinal (第一), in a digit series (一九一) and after a numeral (十一). */
    private static boolean keepsYiTone(Domain domain, int index) {
        int before = index > 0 ? domain.charCps[index - 1] : -1;
        if (before == '第') return true;
        if (before >= 0 && isNumeralCp(before)) return true;
        String text = domain.tokens.get(domain.tokenOf[index]).text();
        int len = text.length();
        int cpCount = 0;
        for (int pos = 0; pos < len; ) {
            int cp = text.codePointAt(pos);
            pos += Character.charCount(cp);
            cpCount++;
            if (!isNumeralCp(cp)) return false;
        }
        return cpCount > 1;
    }

    /** 一 between a verb and a measure word is neutral: 走一趟, 来一趟, 买一个, 睡一觉. */
    private static boolean isVerbMeasure(Domain domain, int index) {
        if (index <= 0 || index + 1 >= domain.tokenOf.length) return false;
        int before = domain.tokenOf[index - 1];
        int after = domain.tokenOf[index + 1];
        MandarinToken current = domain.tokens.get(domain.tokenOf[index]);
        if (before == after && before == domain.tokenOf[index]) {
            if (!isVerb(current) && !"i".equals(current.tag())) return false;
            return current.subwords().contains(sliceCps(domain.charCps, index, index + 2));
        }
        if (!isVerb(domain.tokens.get(before))) return false;
        MandarinToken next = domain.tokens.get(after);
        // Separate tokens: 来 / 一趟, 买 / 一个. A two-character numeral-classifier token is a
        // measure phrase; a longer time word (一会儿) is not.
        String nextText = next.text();
        return domain.tokenOf[index] == after
                && domain.tokenStart[index] == index
                && nextText.codePointCount(0, nextText.length()) == 2
                && next.tag() != null && (next.tag().startsWith("m") || next.tag().startsWith("q"));
    }

    /** 不 in verb + 不 + complement (看不懂) or between identical characters (对不对) is neutral. */
    private static boolean isNeutralBu(Domain domain, int index) {
        MandarinToken token = domain.tokens.get(domain.tokenOf[index]);
        boolean inside = index > 0 && index + 1 < domain.tokenOf.length
                && domain.tokenOf[index] == domain.tokenOf[index - 1]
                && domain.tokenOf[index] == domain.tokenOf[index + 1];
        if (inside && isVerb(token)) {
            String t = token.text();
            if (t.codePointCount(0, t.length()) == 3) return true;
        }
        if (index <= 0 || index + 1 >= domain.charCps.length) return false;
        int left = domain.charCps[index - 1];
        int right = domain.charCps[index + 1];
        int before = index >= 2 ? domain.charCps[index - 2] : -1;
        return left >= 0 && left == right && before != '不' && !isParticleCp(left);
    }

    /** 一 between identical characters is the reduplicated-verb pattern (看一看, 数一数). */
    private static boolean isNeutralYi(Domain domain, int index) {
        if (index <= 0 || index + 1 >= domain.charCps.length) return false;
        int left = domain.charCps[index - 1];
        return left >= 0 && left == domain.charCps[index + 1] && !isNumeralCp(left);
    }

    /**
     * Where a three-syllable token splits at this offset, from its search subwords:
     * 2 = word + syllable, 1 = syllable + word.
     */
    private static int subwordLead(MandarinToken token, int offset) {
        List<String> subwords = token.subwords();
        if (subwords.isEmpty()) return 0;
        String text = token.text();
        String leadStr = sliceTextCps(text, offset, offset + 2);
        String trailStr = sliceTextCps(text, offset + 1, offset + 3);
        boolean lead = subwords.contains(leadStr);
        boolean trail = subwords.contains(trailStr);
        if (lead == trail) return 0;
        return lead ? 2 : 1;
    }

    /** A three-syllable unit: 2 2 3 for word + syllable, verb + object or a repeated character. */
    private static boolean leadingShape(Domain domain, int at) {
        int first = domain.charCps[at];
        int second = domain.charCps[at + 1];
        int third = domain.charCps[at + 2];
        if (first == second && second == third) return true;
        if (first == '我' || first == '你') return false;
        int a = domain.tokenOf[at];
        int b = domain.tokenOf[at + 1];
        int c = domain.tokenOf[at + 2];
        if (a == b && b == c) {
            MandarinToken token = domain.tokens.get(a);
            int lead = subwordLead(token, at - domain.tokenStart[at]);
            if (lead == 2) return true;
            if (lead == 1) return false;
            return isVerb(token);
        }
        if (a == b) return true;
        if (b == c) return isVerb(domain.tokens.get(a));
        return isVerb(domain.tokens.get(a));
    }

    /** Lower a maximal third-tone run: pairs from the left, an odd run ends with three syllables. */
    private static void lowerRun(Domain domain, boolean[] lowered, int start, int end) {
        int count = end - start;
        if (count == 1) return;
        int pairEnd = count % 2 == 1 ? end - 3 : end;
        for (int at = start; at < pairEnd; at += 2) lower(domain, lowered, at);
        if (count % 2 == 1) {
            int at = end - 3;
            if (leadingShape(domain, at)) lower(domain, lowered, at);
            lower(domain, lowered, at + 1);
        }
    }

    private static void lower(Domain domain, boolean[] lowered, int at) {
        if (domain.surface[at] != 3) return;
        domain.surface[at] = 2;
        lowered[at] = true;
    }

    /** 6 and 7 tell layer 3 which mark to write. A neutral after a lowered third tone stays unmarked. */
    private static int neutralMark(Domain domain, int index, boolean[] lowered) {
        if (index <= 0) return NEUTRAL;
        int before = domain.surface[index - 1];
        if (before == 1 || before == 4) return NEUTRAL_GRAVE;
        if (before != 2 || lowered[index - 1]) return NEUTRAL;
        return finalClass(domain.letters[index]).equals("full") ? NEUTRAL_HOOK : NEUTRAL;
    }

    private static boolean isNumeralCp(int code) {
        if (code < 0) return false;
        if (Character.isDigit(code) && Character.getType(code) == Character.DECIMAL_DIGIT_NUMBER) {
            return true;
        }
        return code <= 0xFFFF && HAN_NUMERALS.indexOf((char) code) >= 0;
    }

    private static boolean isParticleCp(int code) {
        return code >= 0 && code <= 0xFFFF && PARTICLE_CHARACTERS.indexOf((char) code) >= 0;
    }

    private static String sliceCps(int[] cps, int start, int end) {
        if (start < 0 || end > cps.length || start >= end) return "";
        StringBuilder out = new StringBuilder(end - start);
        for (int i = start; i < end; i++) {
            int cp = cps[i];
            if (cp >= 0) out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static String sliceTextCps(String text, int startCp, int endCp) {
        if (startCp < 0 || startCp >= endCp) return "";
        int len = text.length();
        int cpIdx = 0;
        int utf16Start = -1;
        int pos = 0;
        while (pos < len && cpIdx < endCp) {
            if (cpIdx == startCp) utf16Start = pos;
            int cp = text.codePointAt(pos);
            pos += Character.charCount(cp);
            cpIdx++;
        }
        if (utf16Start < 0 || cpIdx < endCp) return "";
        return text.substring(utf16Start, pos);
    }

    private static final class Domain {
        final List<MandarinToken> tokens;
        final int[] charCps;
        final int[] tokenOf;
        final int[] tokenStart;
        final String[] letters;
        final int[] realTone;
        final boolean[] neutral;
        final boolean[] alwaysNeutral;
        final int[] surface;

        Domain(List<MandarinToken> tokens, int[] charCps, int[] tokenOf, int[] tokenStart,
               String[] letters, int[] realTone, boolean[] neutral,
               boolean[] alwaysNeutral, int[] surface) {
            this.tokens = tokens;
            this.charCps = charCps;
            this.tokenOf = tokenOf;
            this.tokenStart = tokenStart;
            this.letters = letters;
            this.realTone = realTone;
            this.neutral = neutral;
            this.alwaysNeutral = alwaysNeutral;
            this.surface = surface;
        }
    }

    // ---------------------------------------------------------------- layer 3 internals

    private static void flushRealize(List<Slot> run, List<List<String>> out) {
        if (run.isEmpty()) return;
        int[] tones = new int[run.size()];
        for (int index = 0; index < run.size(); index++) tones[index] = run.get(index).tone;
        int[] realized = realizeNeutralTones(tones);
        for (int index = 0; index < run.size(); index++) {
            Slot slot = run.get(index);
            out.get(slot.token).set(slot.at, slot.letters + realized[index]);
        }
        run.clear();
    }

    /**
     * A tone 4 before a tone 4 is written flat; before a neutral it is written flat and the neutral
     * takes the grave. Uses the input snapshot, so a realized digit never feeds a later decision.
     */
    public static int[] realizeNeutralTones(int[] input) {
        int[] out = new int[input.length];
        for (int index = 0; index < input.length; index++) out[index] = input[index] == 5 ? NEUTRAL : input[index];
        int[] base = out.clone();
        for (int index = 0; index + 1 < base.length; index++) {
            if (base[index] != 4) continue;
            int next = base[index + 1];
            if (next == 4) {
                out[index] = 1;
            } else if (next == NEUTRAL || next == NEUTRAL_GRAVE || next == NEUTRAL_HOOK) {
                out[index] = 1;
                out[index + 1] = NEUTRAL_GRAVE;
            }
        }
        return out;
    }

    private static final class Slot {
        final int token;
        final int at;
        final String letters;
        final int tone;

        Slot(int token, int at, String letters, int tone) {
            this.token = token;
            this.at = at;
            this.letters = letters;
            this.tone = tone;
        }
    }

    // ---------------------------------------------------------------- shared syllable parsing

    /** The final class of a reading: a reduced open e, a high vowel, or any other full vowel. */
    public static String finalClass(String letters) {
        String fin = ZERO_ONSET_FINALS.get(letters);
        if (fin == null) {
            String onset = "";
            for (String candidate : ONSETS) {
                if (letters.startsWith(candidate)) {
                    onset = candidate;
                    break;
                }
            }
            fin = letters.substring(onset.length());
        }
        if ("e".equals(fin)) return "reduced";
        if ("i".equals(fin) || "u".equals(fin) || "ü".equals(fin)) return "high";
        return "full";
    }

    static int digit(String numbered) {
        if (numbered == null || numbered.isEmpty()) return -1;
        char last = numbered.charAt(numbered.length() - 1);
        return last >= '0' && last <= '7' ? last - '0' : -1;
    }

    static String letters(String numbered) {
        if (numbered == null || numbered.isEmpty()) return "";
        char last = numbered.charAt(numbered.length() - 1);
        return last >= '0' && last <= '7' ? numbered.substring(0, numbered.length() - 1) : numbered;
    }

    private static final String[] ONSETS = {
            "zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
            "z", "c", "s", "j", "q", "x", "r"
    };
    /** A zero-onset spelling and the final it stands for. */
    private static final java.util.Map<String, String> ZERO_ONSET_FINALS = zeroOnsetFinals();

    private static java.util.Map<String, String> zeroOnsetFinals() {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        String[][] rows = {
                {"yi", "i"}, {"ya", "ia"}, {"ye", "ie"}, {"yao", "iao"}, {"you", "iou"},
                {"yan", "ian"}, {"yin", "in"}, {"yang", "iang"}, {"ying", "ing"},
                {"yong", "iong"}, {"yu", "ü"}, {"yue", "üe"}, {"yuan", "üan"}, {"yun", "ün"},
                {"wu", "u"}, {"wa", "ua"}, {"wo", "uo"}, {"wai", "uai"}, {"wei", "uei"},
                {"wan", "uan"}, {"wen", "uen"}, {"wang", "uang"}, {"weng", "ueng"},
        };
        for (String[] row : rows) map.put(row[0], row[1]);
        return map;
    }
}
