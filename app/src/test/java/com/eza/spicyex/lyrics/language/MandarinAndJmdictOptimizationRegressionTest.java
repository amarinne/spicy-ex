package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.language.mandarin.ClasspathPackSource;
import com.eza.spicyex.lyrics.language.mandarin.G2pMModel;
import com.eza.spicyex.lyrics.language.mandarin.MandarinEza;
import com.eza.spicyex.lyrics.language.mandarin.MandarinG2pM;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReader;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReadingLine;
import com.eza.spicyex.lyrics.language.mandarin.MandarinSandhi;
import com.eza.spicyex.lyrics.language.mandarin.MandarinSegmenter;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Regression checks for pack tamper verification, byte-parser rejection, G2pM top-K tie-breaking,
 * fused layer 2-4 rendering parity, FuriganaTable retained budget, and multi-thread determinism.
 */
public class MandarinAndJmdictOptimizationRegressionTest {
    private static final String[] PACK_MEMBERS = {
            "model.f32", "model-vocab.json", "classes.txt", "characters.tsv", "digest.json",
            "phrases.tsv", "t2s.tsv", "jieba.tsv", "hmm.json"
    };

    @Test
    public void everyMandarinPackMemberTamperIsRejectedAfterSuccessfulLoad() throws Exception {
        ClasspathPackSource real = new ClasspathPackSource();
        MandarinReader good = MandarinReader.load(real);
        assertNotNull(good);

        for (String target : PACK_MEMBERS) {
            MandarinReader.PackSource tampered = new MandarinReader.PackSource() {
                @Override public byte[] manifest() throws IOException { return real.manifest(); }

                @Override public byte[] file(String fileName) throws IOException {
                    byte[] bytes = real.file(fileName).clone();
                    if (target.equals(fileName)) {
                        bytes[bytes.length / 2] ^= 0x01;
                    }
                    return bytes;
                }
            };
            try {
                MandarinReader.load(tampered);
                fail("Tampered member must be rejected: " + target);
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains(target));
            }
        }
    }

    @Test
    public void byteParsersRejectMalformedVocabDigestAndHmm() throws Exception {
        ClasspathPackSource real = new ClasspathPackSource();
        JsonObject manifest = JsonParser.parseString(
                new String(real.manifest(), StandardCharsets.UTF_8)).getAsJsonObject();

        // Malformed vocab JSON
        try {
            MandarinG2pM.load(manifest, real.file("model.f32"),
                    "{\"tokens\":[123],\"padIndex\":0,\"unkIndex\":1,\"bosIndex\":2,\"eosIndex\":3}"
                            .getBytes(StandardCharsets.UTF_8),
                    real.file("classes.txt"), real.file("characters.tsv"),
                    real.file("digest.json"), real.file("phrases.tsv"), real.file("t2s.tsv"));
            fail("Non-string vocab token must throw");
        } catch (IllegalArgumentException expected) {
            // expected
        }

        // Malformed digest JSON (multi-char key)
        try {
            MandarinG2pM.load(manifest, real.file("model.f32"),
                    real.file("model-vocab.json"),
                    real.file("classes.txt"), real.file("characters.tsv"),
                    "{\"ab\":[\"a1\"]}".getBytes(StandardCharsets.UTF_8),
                    real.file("phrases.tsv"), real.file("t2s.tsv"));
            fail("Multi-char digest key must throw");
        } catch (IllegalArgumentException expected) {
            // expected
        }

        // Malformed HMM JSON (missing emission)
        try {
            MandarinSegmenter.load(real.file("jieba.tsv"),
                    "{\"start\":[0,0,0,0],\"transition\":[[0,0,0,0],[0,0,0,0],[0,0,0,0],[0,0,0,0]]}"
                            .getBytes(StandardCharsets.UTF_8));
            fail("Missing HMM emission must throw");
        } catch (IllegalArgumentException expected) {
            // expected
        }

        // Malformed HMM emission key (2 code points)
        try {
            MandarinSegmenter.load(real.file("jieba.tsv"),
                    ("{\"start\":[0,0,0,0],"
                            + "\"transition\":[[0,0,0,0],[0,0,0,0],[0,0,0,0],[0,0,0,0]],"
                            + "\"emission\":[{\"ab\":-1.0},{},{},{}]}")
                            .getBytes(StandardCharsets.UTF_8));
            fail("Multi-char HMM emission key must throw");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    @Test
    public void g2pmTopKPreservesExactTieOrderAndProbabilities() {
        int vocab = 4;
        int classes = 40;
        Map<String, float[]> tensors = new HashMap<>();
        tensors.put("embedding.weight", new float[vocab * G2pMModel.INPUT_SIZE]);
        tensors.put("lstm.weight_ih_l0", new float[G2pMModel.HIDDEN_SIZE * 4 * G2pMModel.INPUT_SIZE]);
        tensors.put("lstm.weight_hh_l0", new float[G2pMModel.HIDDEN_SIZE * 4 * G2pMModel.HIDDEN_SIZE]);
        tensors.put("lstm.bias_ih_l0", new float[G2pMModel.HIDDEN_SIZE * 4]);
        tensors.put("lstm.bias_hh_l0", new float[G2pMModel.HIDDEN_SIZE * 4]);
        tensors.put("lstm.weight_ih_l0_reverse", new float[G2pMModel.HIDDEN_SIZE * 4 * G2pMModel.INPUT_SIZE]);
        tensors.put("lstm.weight_hh_l0_reverse", new float[G2pMModel.HIDDEN_SIZE * 4 * G2pMModel.HIDDEN_SIZE]);
        tensors.put("lstm.bias_ih_l0_reverse", new float[G2pMModel.HIDDEN_SIZE * 4]);
        tensors.put("lstm.bias_hh_l0_reverse", new float[G2pMModel.HIDDEN_SIZE * 4]);
        tensors.put("logit_layer.0.weight", new float[G2pMModel.HIDDEN_SIZE * G2pMModel.HIDDEN_SIZE * 2]);
        tensors.put("logit_layer.0.bias", new float[G2pMModel.HIDDEN_SIZE]);
        tensors.put("logit_layer.2.weight", new float[classes * G2pMModel.HIDDEN_SIZE]);
        float[] bias = new float[classes];
        // Ties at indices 5, 12, 20 with highest logit 3.0f, and 2, 7 with 2.0f.
        bias[5] = 3.0f;
        bias[12] = 3.0f;
        bias[20] = 3.0f;
        bias[2] = 2.0f;
        bias[7] = 2.0f;
        tensors.put("logit_layer.2.bias", bias);

        G2pMModel model = new G2pMModel(tensors, vocab, classes);
        G2pMModel.Top[][] top5 = model.predict(new int[]{0, 1, 2}, new int[]{1}, 5);
        assertEquals(5, top5[0].length);
        assertEquals(5, top5[0][0].index);
        assertEquals(12, top5[0][1].index);
        assertEquals(20, top5[0][2].index);
        assertEquals(2, top5[0][3].index);
        assertEquals(7, top5[0][4].index);

        G2pMModel.Top[][] all = model.predict(new int[]{0, 1, 2}, new int[]{1}, classes);
        assertEquals(classes, all[0].length);
        double sum = 0.0;
        for (G2pMModel.Top t : all[0]) sum += t.probability;
        assertEquals(1.0, sum, 1e-6);
        for (int i = 0; i < 5; i++) {
            assertEquals(top5[0][i].index, all[0][i].index);
            assertEquals(top5[0][i].logit, all[0][i].logit, 0f);
            assertEquals(top5[0][i].probability, all[0][i].probability, 1e-12);
        }
    }

    @Test
    public void fusedEzaRenderMatchesTwoPassAndSingleCharFastPath() throws Exception {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);
        String[] samples = {
                "的", "了", "一", "不", "行", "長", "A", " ", "\uD83D\uDE42", "\u9FA6",
                "他说得确实在理", "我的哥哥姐姐妹妹", "看一看走一趟看不懂对不对",
                "caf\u0065\u0301 朋友在銀行。\r\n東西", "睡得着"
        };
        for (String sample : samples) {
            MandarinReadingLine line = reader.read(sample);
            String fusedToned = MandarinEza.render(line, true);
            String refToned = MandarinEza.render(line, MandarinSandhi.surfaceAndRealize(line), true);
            assertEquals("toned mismatch for " + sample, refToned, fusedToned);

            String fusedPlain = MandarinEza.render(line, false);
            String refPlain = MandarinEza.render(line, MandarinSandhi.surfaceAndRealize(line), false);
            assertEquals("plain mismatch for " + sample, refPlain, fusedPlain);
        }
    }

    @Test
    public void concurrentMandarinAndJmdictReadsAreBitExact() throws Exception {
        MandarinReader reader = MandarinReadings.reader();
        assertNotNull(reader);
        FuriganaTable furigana = JapaneseReadingEngine.shared().jmdictFurigana();
        assertTrue("FuriganaTable retainedBytes <= 18 MiB",
                furigana.retainedBytes() <= 18L * 1024 * 1024);

        String[] lines = {
                "他说得确实在理", "我的哥哥在银行工作", "妹妹看一看这本书",
                "暈開了結局", "睡得着觉吗", "一会儿买一个苹果", "的", "了"
        };
        String[] expected = new String[lines.length];
        for (int i = 0; i < lines.length; i++) {
            expected[i] = MandarinEza.render(reader.read(lines[i]), true);
        }

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                futures.add(pool.submit((Callable<Void>) () -> {
                    for (int iter = 0; iter < 25; iter++) {
                        for (int i = 0; i < lines.length; i++) {
                            String actual = MandarinEza.render(reader.read(lines[i]), true);
                            assertEquals(expected[i], actual);
                        }
                        assertNotNull(furigana.lookup("明日|あした"));
                    }
                    return null;
                }));
            }
            for (Future<Void> f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }
    }
}
