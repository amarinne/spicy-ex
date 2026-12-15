package com.eza.spicyex.lyrics.language;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Optional parity tests against local tone-rhyme and held-out lyric corpora. Because those
 * fixtures hold copyrighted lyrics, supply paths via {@code -Dspicy.rhymeFixture=PATH} and
 * {@code -Dspicy.heldoutCorpus=PATH}. Both tests skip when no local fixture is configured.
 */
public class ChineseSongGuessParityTest {
    @Test
    public void matchesTheDesktopFixtureAndKeepsLabeledCallsCorrect() throws Exception {
        String prop = System.getProperty("spicy.rhymeFixture");
        File file = (prop == null || prop.isEmpty()) ? null : new File(prop);
        Assume.assumeTrue("local rhyme fixture not configured", file != null && file.isFile());
        JsonObject fixture;
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            fixture = JsonParser.parseReader(reader).getAsJsonObject();
        }
        assertEquals("spicy.chinese-rhyme-guess-parity.v1", fixture.get("schema").getAsString());
        assertEquals("tone-rhyme-v4", fixture.get("revision").getAsString());
        assertEquals("tone-rhyme-v6", ChineseSongGuess.REVISION);
        int rows = 0, agree = 0, labeled = 0, confident = 0, wrong = 0;
        List<String> mismatches = new ArrayList<>();
        List<String> wrongCalls = new ArrayList<>();
        for (JsonElement element : fixture.getAsJsonArray("songs")) {
            JsonObject song = element.getAsJsonObject();
            List<String> lines = new ArrayList<>();
            for (JsonElement line : song.getAsJsonArray("lines")) lines.add(line.getAsString());
            JsonObject want = song.getAsJsonObject("expected");
            String wantDecision = want.get("decision").isJsonNull() ? null : want.get("decision").getAsString();
            String label = song.get("label").isJsonNull() ? null : song.get("label").getAsString();
            ChineseSongGuess.Result got = ChineseSongGuess.guess(lines);
            rows++;
            if (same(wantDecision, got.language)) {
                agree++;
            } else {
                mismatches.add(String.format(Locale.ROOT,
                        "%s: v4=%s(%.4f) v6=%s(%.4f) | jz=%.2f mz=%.2f tone=%.3f cross=%.3f markers=%d lines=%d",
                        song.get("id").getAsString(), wantDecision, want.get("probability").getAsDouble(),
                        got.language, got.probability,
                        got.jyutpingZ, got.mandarinZ, got.toneExcess, got.crossToneExcess,
                        got.cantoneseMarkers, got.lineCount));
            }
            if (label != null) {
                labeled++;
                if (got.language != null) {
                    confident++;
                    if (!label.equals(got.language)) wrongCalls.add(song.get("id").getAsString() + " → " + got.language);
                }
            }
            if (song.get("id").getAsString().startsWith("cache:2kfufwz1iEl1y2D")) {
                assertTrue("K房 must not become a confident Mandarin call",
                        !ChineseSongGuess.CMN.equals(got.language));
            }
        }
        wrong = wrongCalls.size();
        System.out.println(String.format(Locale.ROOT,
                "%s vs desktop v4 fixture: %d/%d match v4 (%.1f%%); labeled %d, confident %d, wrong %d",
                ChineseSongGuess.REVISION, agree, rows, 100.0 * agree / rows, labeled, confident, wrong));
        for (String line : mismatches) System.out.println("  diff " + line);
        assertTrue("wrong confident calls: " + wrongCalls, wrongCalls.isEmpty());
        assertTrue("confident labeled calls " + confident, confident >= 170);
        assertTrue("v4 baseline agreement " + agree + "/" + rows, agree * 100 >= rows * 90);
    }

    @Test
    public void heldOutCorpusKeepsZeroFalseCantoneseAndPinsNamedCases() throws Exception {
        File file = resolveHeldOutFile();
        Assume.assumeTrue("private held-out corpus not present", file != null && file.isFile());
        JsonObject corpus;
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            corpus = JsonParser.parseReader(reader).getAsJsonObject();
        }
        assertEquals("spicy.chinese-song-guess-heldout.v1", corpus.get("schema").getAsString());
        int total = 0, yueTotal = 0, cmnTotal = 0;
        int yueDecided = 0, cmnDecided = 0, undecided = 0;
        List<String> falseCantonese = new ArrayList<>();
        List<String> falseMandarin = new ArrayList<>();
        boolean sawWdyg = false;
        boolean sawTemplatedTrap = false;

        for (JsonElement element : corpus.getAsJsonArray("songs")) {
            JsonObject song = element.getAsJsonObject();
            String id = song.get("id").getAsString();
            String title = song.get("title").getAsString();
            String label = song.get("label").getAsString();
            List<String> lines = new ArrayList<>();
            for (JsonElement line : song.getAsJsonArray("lines")) lines.add(line.getAsString());
            ChineseSongGuess.Result got = ChineseSongGuess.guess(lines);
            total++;
            if (ChineseSongGuess.YUE.equals(label)) yueTotal++; else cmnTotal++;
            if (got.language == null) {
                undecided++;
            } else if (label.equals(got.language)) {
                if (ChineseSongGuess.YUE.equals(label)) yueDecided++; else cmnDecided++;
            } else if (ChineseSongGuess.YUE.equals(got.language)) {
                falseCantonese.add(String.format(Locale.ROOT, "%s (%s) p=%.4f", title, id, got.probability));
            } else {
                falseMandarin.add(String.format(Locale.ROOT, "%s (%s) p=%.4f", title, id, got.probability));
            }

            if ("trigger:wdyg:lyricsplus".equals(id)) {
                sawWdyg = true;
                assertEquals("Where Did U Go LyricsPlus payload must classify as Cantonese",
                        ChineseSongGuess.YUE, got.language);
                assertTrue("Where Did U Go probability should stay > 0.90, got " + got.probability,
                        got.probability > 0.90);
                if (song.has("plainLines") && !song.get("plainLines").isJsonNull()) {
                    List<String> plain = new ArrayList<>();
                    for (JsonElement line : song.getAsJsonArray("plainLines")) plain.add(line.getAsString());
                    ChineseSongGuess.Result plainGot = ChineseSongGuess.guess(plain);
                    assertTrue("Where Did U Go alternate layout must never classify as Mandarin",
                            !ChineseSongGuess.CMN.equals(plainGot.language));
                    assertTrue("Where Did U Go alternate layout should stay strongly Cantonese-leaning",
                            plainGot.probability > 0.70);
                }
            }
            if ("像我這樣的人".equals(title)) {
                sawTemplatedTrap = true;
                assertTrue("Templated Mandarin song must not become confident Cantonese",
                        !ChineseSongGuess.YUE.equals(got.language));
            }
            // Same-melody pairs must never flip to the wrong confident language.
            for (JsonElement tag : song.getAsJsonArray("tags")) {
                if (tag.getAsString().startsWith("same_melody_pair:")) {
                    assertTrue("Same-melody pair flipped: " + title + " expected " + label + " got " + got.language,
                            got.language == null || label.equals(got.language));
                }
            }
        }
        System.out.println(String.format(Locale.ROOT,
                "held-out corpus (%d songs: %d yue, %d cmn): yue_dec=%d/%d cmn_dec=%d/%d undec=%d FP_yue=%d FP_cmn=%d",
                total, yueTotal, cmnTotal, yueDecided, yueTotal, cmnDecided, cmnTotal,
                undecided, falseCantonese.size(), falseMandarin.size()));
        assertTrue("expected >= 200 held-out songs, got " + total, total >= 200);
        assertTrue("missing Where Did U Go trigger case", sawWdyg);
        assertTrue("missing templated Mandarin trap case", sawTemplatedTrap);
        assertTrue("false Cantonese calls on held-out Mandarin songs: " + falseCantonese, falseCantonese.isEmpty());
        assertTrue("false Mandarin calls on held-out Cantonese songs: " + falseMandarin, falseMandarin.isEmpty());
        assertTrue("held-out Cantonese recall dropped: " + yueDecided + "/" + yueTotal, yueDecided >= 105);
        assertTrue("held-out Mandarin recall dropped: " + cmnDecided + "/" + cmnTotal, cmnDecided >= 120);
    }

    private static File resolveHeldOutFile() {
        String prop = System.getProperty("spicy.heldoutCorpus");
        if (prop == null || prop.isEmpty()) return null;
        return new File(prop);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
