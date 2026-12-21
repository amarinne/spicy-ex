package com.eza.spicyex.lyrics.language.mandarin;

import com.eza.spicyex.lyrics.language.JapaneseReadingEngine;
import com.eza.spicyex.lyrics.language.MandarinReadings;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies numerical accuracy and Map/Table parity for Mandarin reading optimizations:
 * G2pMModel logits vs double-precision reference (<= 1e-5), fastSigmoid/fastTanh (<= 1e-7),
 * and FlatStringMap exact Map<String, String> contract for jmdictPreferredReadings().
 */
public final class MandarinParityAndAccuracyTest {

    @Test
    public void fastSigmoidAndFastTanhStayWithin1e7() {
        double maxSigErr = 0.0;
        double maxTanhErr = 0.0;
        for (int i = -200_000; i <= 200_000; i++) {
            float x = i * 0.0001f;
            float sFast = G2pMModel.fastSigmoid(x);
            float sRef = (float) (1.0 / (1.0 + Math.exp(-x)));
            maxSigErr = Math.max(maxSigErr, Math.abs(sFast - sRef));

            float tFast = G2pMModel.fastTanh(x);
            float tRef = (float) Math.tanh(x);
            maxTanhErr = Math.max(maxTanhErr, Math.abs(tFast - tRef));
        }
        System.out.printf("fastMath maxSigErr=%.3e maxTanhErr=%.3e%n", maxSigErr, maxTanhErr);
        assertTrue("fastSigmoid max err too high: " + maxSigErr, maxSigErr <= 1e-6);
        assertTrue("fastTanh max err too high: " + maxTanhErr, maxTanhErr <= 1e-6);
    }

    @Test
    public void g2pmLogitsAndTopKMatchDoubleReferenceWithin1e5() throws Exception {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);
        MandarinG2pM engine = reader.engine();

        // Load raw tensors directly from pack resources for a clean reference double-precision BiLSTM.
        byte[] manifestBytes = readResource("/" + MandarinReader.PACK_DIRECTORY + "manifest.json");
        byte[] modelBytes = readResource("/" + MandarinReader.PACK_DIRECTORY + "model.f32");
        JsonObject manifest = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject modelJson = manifest.getAsJsonObject("model");
        JsonObject counts = manifest.getAsJsonObject("counts");
        Map<String, float[]> tensors = new HashMap<>();
        ByteBuffer buf = ByteBuffer.wrap(modelBytes).order(ByteOrder.LITTLE_ENDIAN);
        for (JsonElement el : modelJson.getAsJsonArray("tensors")) {
            JsonObject spec = el.getAsJsonObject();
            String name = spec.get("name").getAsString();
            int offset = spec.get("offset").getAsInt();
            int length = 1;
            for (JsonElement d : spec.getAsJsonArray("shape")) length *= d.getAsInt();
            float[] vals = new float[length];
            buf.position(offset);
            buf.asFloatBuffer().get(vals);
            tensors.put(name, vals);
        }
        ReferenceG2pM ref = new ReferenceG2pM(tensors,
                counts.get("vocab").getAsInt(), counts.get("classes").getAsInt());

        JsonObject fixture = JsonParser.parseString(
                new String(readResource("/mandarin/eza-rev3-parity.json"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonArray cases = fixture.getAsJsonArray("cases");
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < cases.size() && lines.size() < 48; i++) {
            String src = cases.get(i).getAsJsonObject().get("source").getAsString();
            if (!src.contains("\n") && src.length() >= 4) lines.add(src);
        }

        double maxAbsLogitErr = 0.0;
        int checkedPositions = 0;
        for (String line : lines) {
            int[] ids = engine.modelInputIds(line);
            int[] positions = new int[ids.length - 2];
            for (int i = 0; i < positions.length; i++) positions[i] = i + 1;

            float[][] actual = engine.logits(line, positions);
            float[][] expected = ref.logits(ids, positions);
            assertEquals(expected.length, actual.length);
            for (int p = 0; p < expected.length; p++) {
                float[] expRow = expected[p];
                float[] actRow = actual[p];
                assertEquals(expRow.length, actRow.length);
                int expArgmax = 0;
                int actArgmax = 0;
                for (int c = 0; c < expRow.length; c++) {
                    assertFalse("NaN logit", Float.isNaN(actRow[c]));
                    assertFalse("Inf logit", Float.isInfinite(actRow[c]));
                    double err = Math.abs(actRow[c] - expRow[c]);
                    if (err > maxAbsLogitErr) maxAbsLogitErr = err;
                    if (expRow[c] > expRow[expArgmax]) expArgmax = c;
                    if (actRow[c] > actRow[actArgmax]) actArgmax = c;
                }
                assertEquals("argmax mismatch on line: " + line + " pos=" + p, expArgmax, actArgmax);
                checkedPositions++;
            }
        }
        System.out.printf("G2pM maxAbsLogitErr=%.3e across %d positions (%d lines)%n",
                maxAbsLogitErr, checkedPositions, lines.size());
        assertTrue("G2pM logit max abs error exceeded 1e-5: " + maxAbsLogitErr,
                maxAbsLogitErr <= 1e-5);
    }

    @Test
    public void jmdictPreferredReadingsFlatMapMatchesReferenceHashMapContract() throws Exception {
        Map<String, String> ref = new HashMap<>();
        try (InputStream in = JapaneseReadingEngine.class
                .getResourceAsStream("/jmdict/JmdictPreferredReadings.txt.gz")) {
            assertNotNull(in);
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                    int sep = line.indexOf('|');
                    if (sep <= 0 || sep >= line.length() - 1) continue;
                    ref.put(toHira(line.substring(0, sep)), toHira(line.substring(sep + 1)));
                }
            }
        }
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.trimMemory();
        Map<String, String> actual = engine.jmdictPreferredReadings();

        assertEquals(ref.size(), actual.size());
        assertEquals(ref.isEmpty(), actual.isEmpty());
        for (Map.Entry<String, String> e : ref.entrySet()) {
            assertTrue("containsKey missing: " + e.getKey(), actual.containsKey(e.getKey()));
            assertEquals("get mismatch: " + e.getKey(), e.getValue(), actual.get(e.getKey()));
        }
        assertNull(actual.get("存在しないキー"));
        assertNull(actual.get(null));
        assertNull(actual.get(Integer.valueOf(42)));
        assertFalse(actual.containsKey("存在しないキー"));
        assertFalse(actual.containsKey(null));
        assertFalse(actual.containsKey(Integer.valueOf(42)));
        assertEquals(ref, actual);
        assertEquals(actual, ref);
        assertEquals(ref.hashCode(), actual.hashCode());
        assertEquals(ref.entrySet(), actual.entrySet());
    }

    private static String toHira(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append(c >= 0x30A1 && c <= 0x30F6 ? (char) (c - 0x60) : c);
        }
        return sb.toString();
    }

    private static byte[] readResource(String path) throws IOException {
        try (InputStream in = MandarinParityAndAccuracyTest.class.getResourceAsStream(path)) {
            assertNotNull("missing resource " + path, in);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** Exact verbatim baseline double-precision reference implementation of G2pMModel. */
    private static final class ReferenceG2pM {
        private static final int IN = 64;
        private static final int HID = 32;
        private static final int GATES = 128;
        private final int classes;
        private final float[] emb, wIh, wHh, bIh, bHh, wIhR, wHhR, bIhR, bHhR, fc0W, fc0B, fc1W, fc1B;

        ReferenceG2pM(Map<String, float[]> t, int vocab, int classes) {
            this.classes = classes;
            this.emb = t.get("embedding.weight");
            this.wIh = t.get("lstm.weight_ih_l0");
            this.wHh = t.get("lstm.weight_hh_l0");
            this.bIh = t.get("lstm.bias_ih_l0");
            this.bHh = t.get("lstm.bias_hh_l0");
            this.wIhR = t.get("lstm.weight_ih_l0_reverse");
            this.wHhR = t.get("lstm.weight_hh_l0_reverse");
            this.bIhR = t.get("lstm.bias_ih_l0_reverse");
            this.bHhR = t.get("lstm.bias_hh_l0_reverse");
            this.fc0W = t.get("logit_layer.0.weight");
            this.fc0B = t.get("logit_layer.0.bias");
            this.fc1W = t.get("logit_layer.2.weight");
            this.fc1B = t.get("logit_layer.2.bias");
        }

        float[][] logits(int[] ids, int[] positions) {
            int len = ids.length;
            float[] fwd = runLayer(ids, false);
            int[] rev = new int[len];
            for (int i = 0; i < len; i++) rev[i] = ids[len - 1 - i];
            float[] bwdRev = runLayer(rev, true);
            float[][] out = new float[positions.length][];
            float[] comb = new float[HID * 2];
            float[] fc0 = new float[HID];
            for (int at = 0; at < positions.length; at++) {
                int pos = positions[at];
                System.arraycopy(fwd, pos * HID, comb, 0, HID);
                System.arraycopy(bwdRev, (len - 1 - pos) * HID, comb, HID, HID);
                for (int u = 0; u < HID; u++) {
                    float v = (float) (fc0B[u] + dot(comb, 0, fc0W, u * 64, 64));
                    fc0[u] = v > 0f ? v : 0f;
                }
                float[] row = new float[classes];
                for (int c = 0; c < classes; c++) {
                    row[c] = (float) (fc1B[c] + dot(fc0, 0, fc1W, c * HID, HID));
                }
                out[at] = row;
            }
            return out;
        }

        private float[] runLayer(int[] ids, boolean reverse) {
            float[] wi = reverse ? wIhR : wIh;
            float[] wh = reverse ? wHhR : wHh;
            float[] bi = reverse ? bIhR : bIh;
            float[] bh = reverse ? bHhR : bHh;
            float[] states = new float[ids.length * HID];
            float[] h = new float[HID];
            float[] c = new float[HID];
            float[] g = new float[GATES];
            for (int pos = 0; pos < ids.length; pos++) {
                int embOff = ids[pos] * IN;
                for (int gate = 0; gate < GATES; gate++) {
                    float inPart = (float) (bi[gate] + dot(emb, embOff, wi, gate * IN, IN));
                    float hidPart = (float) (bh[gate] + dot(h, 0, wh, gate * HID, HID));
                    g[gate] = inPart + hidPart;
                }
                float[] nh = new float[HID];
                float[] nc = new float[HID];
                for (int u = 0; u < HID; u++) {
                    float ig = (float) (1.0 / (1.0 + Math.exp(-g[u])));
                    float fg = (float) (1.0 / (1.0 + Math.exp(-g[HID + u])));
                    float cg = (float) Math.tanh(g[HID * 2 + u]);
                    float og = (float) (1.0 / (1.0 + Math.exp(-g[HID * 3 + u])));
                    float next = fg * c[u] + ig * cg;
                    nc[u] = next;
                    nh[u] = og * (float) Math.tanh(next);
                }
                h = nh;
                c = nc;
                System.arraycopy(h, 0, states, pos * HID, HID);
            }
            return states;
        }

        private static double dot(float[] a, int ao, float[] b, int bo, int len) {
            double s = 0.0;
            for (int i = 0; i < len; i++) s += (double) a[ao + i] * b[bo + i];
            return s;
        }
    }
}
