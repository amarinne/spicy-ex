package com.eza.spicyex.lyrics.language.mandarin;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * A direct Java implementation of the pinned g2pM 0.1.2.5 model (Apache-2.0).
 *
 * <p>Official architecture: embedding 64 -&gt; one-layer BiLSTM (32 hidden per direction) -&gt;
 * FC 32 -&gt; ReLU -&gt; FC 876. PyTorch gate order is [input, forget, cell, output]. The official
 * NumPy inference reverses the sentence for the backward layer, runs the reverse weight matrices,
 * and reverses the resulting hidden states back. This class does the same.
 *
 * <p>All dot products accumulate in double over float32 operands using lazily transposed double
 * weight layouts for register-blocked 4-step outer-product matmuls (AVX2 {@code vfmadd231pd}), a
 * bounded 2,048-token input-projection cache, and branchless range-reduced {@code fastSigmoid} /
 * {@code fastTanh} (&lt; 8e-8 max abs error), matching the reference double-precision port within
 * ~1e-6 absolute.
 */
public final class G2pMModel {
    public static final int INPUT_SIZE = 64;
    public static final int HIDDEN_SIZE = 32;
    private static final int GATE_COUNT = HIDDEN_SIZE * 4;
    /** Bound input-projection cache to the top frequency-ordered tokens (<= 2.0 MiB max). */
    private static final int PROJ_CACHE_LIMIT = 2048;
    private static final int SCRATCH_MAX_STEPS = 256;

    private static final double LOG2_E = 1.4426950408889634;
    private static final double LN_2 = 0.6931471805599453;
    private static final double INV_6 = 1.0 / 6.0;
    private static final double INV_24 = 1.0 / 24.0;
    private static final double INV_120 = 1.0 / 120.0;
    private static final double INV_720 = 1.0 / 720.0;
    private static final double INV_5040 = 1.0 / 5040.0;
    private static final double INV_40320 = 1.0 / 40320.0;
    private static final double INV_362880 = 1.0 / 362880.0;

    /** One ranked class for one position. */
    public static final class Top {
        public final int index;
        public final float logit;
        public final double probability;

        Top(int index, float logit, double probability) {
            this.index = index;
            this.logit = logit;
            this.probability = probability;
        }
    }

    private static final class Scratch {
        float[] forward = new float[64 * HIDDEN_SIZE];
        float[] backward = new float[64 * HIDDEN_SIZE];
        final float[] hidden = new float[HIDDEN_SIZE];
        final float[] cell = new float[HIDDEN_SIZE];
        final float[] nextHidden = new float[HIDDEN_SIZE];
        final float[] nextCell = new float[HIDDEN_SIZE];
        final float[] gates = new float[GATE_COUNT];
        final double[] gateAcc = new double[GATE_COUNT];
        final float[] combined = new float[HIDDEN_SIZE * 2];
        final int[] nzIdx = new int[HIDDEN_SIZE];
        final double[] nzVal = new double[HIDDEN_SIZE];
        double[] classAcc = new double[876];
        final int[] singleIds = new int[3];
        final int[] singlePos = new int[]{1};
        final int[] singleOut = new int[1];

        float[] ensureForward(int steps) {
            int needed = steps * HIDDEN_SIZE;
            if (needed <= forward.length) return forward;
            if (steps <= SCRATCH_MAX_STEPS) {
                int cap = forward.length;
                while (cap < needed) cap <<= 1;
                cap = Math.min(cap, SCRATCH_MAX_STEPS * HIDDEN_SIZE);
                forward = new float[cap];
                return forward;
            }
            return new float[needed];
        }

        float[] ensureBackward(int steps) {
            int needed = steps * HIDDEN_SIZE;
            if (needed <= backward.length) return backward;
            if (steps <= SCRATCH_MAX_STEPS) {
                int cap = backward.length;
                while (cap < needed) cap <<= 1;
                cap = Math.min(cap, SCRATCH_MAX_STEPS * HIDDEN_SIZE);
                backward = new float[cap];
                return backward;
            }
            return new float[needed];
        }

        double[] ensureClassAcc(int classCount) {
            if (classAcc.length < classCount) {
                classAcc = new double[classCount];
            }
            return classAcc;
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private final int vocabularySize;
    private final int classCount;
    private final float[] embedding;
    private final float[] weightIh;
    private final float[] weightHh;
    private final float[] biasIh;
    private final float[] biasHh;
    private final float[] weightIhReverse;
    private final float[] weightHhReverse;
    private final float[] biasIhReverse;
    private final float[] biasHhReverse;
    private final float[] fc0Weight;
    private final float[] fc0Bias;
    private final float[] fc1Weight;
    private final float[] fc1Bias;

    private final int projCacheSize;
    private final AtomicReferenceArray<float[]> fwdInputProj;
    private final AtomicReferenceArray<float[]> bwdInputProj;
    private volatile double[] weightHhTDouble;
    private volatile double[] weightHhReverseTDouble;
    private volatile double[] biasHhDouble;
    private volatile double[] biasHhReverseDouble;
    private volatile double[] fc1WeightTDouble;
    private volatile double[] fc1BiasDouble;

    private static final class FirstStepCache {
        final int tokenId;
        final float[] hidden;
        final float[] cell;

        FirstStepCache(int tokenId, float[] hidden, float[] cell) {
            this.tokenId = tokenId;
            this.hidden = hidden;
            this.cell = cell;
        }
    }

    private volatile FirstStepCache cachedFwdFirst;
    private volatile FirstStepCache cachedBwdFirst;

    public G2pMModel(Map<String, float[]> tensors, int vocabularySize, int classCount) {
        this.vocabularySize = vocabularySize;
        this.classCount = classCount;
        this.embedding = tensor(tensors, "embedding.weight", vocabularySize, INPUT_SIZE);
        this.weightIh = tensor(tensors, "lstm.weight_ih_l0", GATE_COUNT, INPUT_SIZE);
        this.weightHh = tensor(tensors, "lstm.weight_hh_l0", GATE_COUNT, HIDDEN_SIZE);
        this.biasIh = tensor(tensors, "lstm.bias_ih_l0", GATE_COUNT);
        this.biasHh = tensor(tensors, "lstm.bias_hh_l0", GATE_COUNT);
        this.weightIhReverse = tensor(tensors, "lstm.weight_ih_l0_reverse", GATE_COUNT, INPUT_SIZE);
        this.weightHhReverse = tensor(tensors, "lstm.weight_hh_l0_reverse", GATE_COUNT, HIDDEN_SIZE);
        this.biasIhReverse = tensor(tensors, "lstm.bias_ih_l0_reverse", GATE_COUNT);
        this.biasHhReverse = tensor(tensors, "lstm.bias_hh_l0_reverse", GATE_COUNT);
        this.fc0Weight = tensor(tensors, "logit_layer.0.weight", HIDDEN_SIZE, HIDDEN_SIZE * 2);
        this.fc0Bias = tensor(tensors, "logit_layer.0.bias", HIDDEN_SIZE);
        this.fc1Weight = tensor(tensors, "logit_layer.2.weight", classCount, HIDDEN_SIZE);
        this.fc1Bias = tensor(tensors, "logit_layer.2.bias", classCount);
        this.projCacheSize = Math.min(vocabularySize, PROJ_CACHE_LIMIT);
        this.fwdInputProj = new AtomicReferenceArray<>(this.projCacheSize);
        this.bwdInputProj = new AtomicReferenceArray<>(this.projCacheSize);
    }

    public int vocabularySize() {
        return vocabularySize;
    }

    public int classCount() {
        return classCount;
    }

    /** Raw logits for every model position in one forward/backward pass. */
    public float[][] logits(int[] inputIds, int[] positions) {
        validateIds(inputIds);
        float[][] result = new float[positions.length][];
        if (positions.length == 0) return result;
        int length = inputIds.length;
        int minPos = length;
        int maxPos = -1;
        for (int at = 0; at < positions.length; at++) {
            int position = positions[at];
            if (position < 0 || position >= length) {
                throw new IllegalArgumentException("Invalid g2pM position " + position + ".");
            }
            if (position < minPos) minPos = position;
            if (position > maxPos) maxPos = position;
        }
        Scratch s = SCRATCH.get();
        int fwdSteps = maxPos + 1;
        int bwdSteps = length - minPos;
        float[] forward = s.ensureForward(fwdSteps);
        float[] backwardReversed = s.ensureBackward(bwdSteps);
        runLayer(inputIds, length, false, fwdSteps, forward, s);
        runLayer(inputIds, length, true, bwdSteps, backwardReversed, s);
        float[] combined = s.combined;
        int[] nzIdx = s.nzIdx;
        double[] nzVal = s.nzVal;
        double[] acc = s.ensureClassAcc(classCount);
        double[] wT = transposedFc1();
        double[] b1 = fc1BiasAsDouble();
        for (int at = 0; at < positions.length; at++) {
            int position = positions[at];
            System.arraycopy(forward, position * HIDDEN_SIZE, combined, 0, HIDDEN_SIZE);
            int source = (length - 1 - position) * HIDDEN_SIZE;
            System.arraycopy(backwardReversed, source, combined, HIDDEN_SIZE, HIDDEN_SIZE);
            computeFc1Acc(combined, nzIdx, nzVal, wT, b1, acc);
            float[] output = new float[classCount];
            for (int c = 0; c < classCount; c++) {
                output[c] = (float) acc[c];
            }
            result[at] = output;
        }
        return result;
    }

    /** Zero-allocation argmax for a single-character {@code [bos, tokenId, eos]} query. */
    int topClassForSingle(int bosId, int tokenId, int eosId) {
        Scratch s = SCRATCH.get();
        int[] ids = s.singleIds;
        ids[0] = bosId;
        ids[1] = tokenId;
        ids[2] = eosId;
        topClasses(ids, 3, s.singlePos, 1, s.singleOut);
        return s.singleOut[0];
    }

    /** Argmax class index for every requested model position without allocating float[classCount]. */
    void topClasses(int[] inputIds, int inputLength, int[] positions, int posCount, int[] outClasses) {
        if (posCount == 0) return;
        int minPos = inputLength;
        int maxPos = -1;
        for (int at = 0; at < posCount; at++) {
            int position = positions[at];
            if (position < minPos) minPos = position;
            if (position > maxPos) maxPos = position;
        }
        Scratch s = SCRATCH.get();
        int fwdSteps = maxPos + 1;
        int bwdSteps = inputLength - minPos;
        float[] forward = s.ensureForward(fwdSteps);
        float[] backwardReversed = s.ensureBackward(bwdSteps);
        runLayer(inputIds, inputLength, false, fwdSteps, forward, s);
        runLayer(inputIds, inputLength, true, bwdSteps, backwardReversed, s);
        float[] combined = s.combined;
        int[] nzIdx = s.nzIdx;
        double[] nzVal = s.nzVal;
        double[] acc = s.ensureClassAcc(classCount);
        double[] wT = transposedFc1();
        double[] b1 = fc1BiasAsDouble();
        int classes = this.classCount;
        for (int at = 0; at < posCount; at++) {
            int position = positions[at];
            System.arraycopy(forward, position * HIDDEN_SIZE, combined, 0, HIDDEN_SIZE);
            int source = (inputLength - 1 - position) * HIDDEN_SIZE;
            System.arraycopy(backwardReversed, source, combined, HIDDEN_SIZE, HIDDEN_SIZE);
            computeFc1Acc(combined, nzIdx, nzVal, wT, b1, acc);
            int best = 0;
            float bestVal = (float) acc[0];
            for (int c = 1; c < classes; c++) {
                float val = (float) acc[c];
                if (val > bestVal) {
                    bestVal = val;
                    best = c;
                }
            }
            outClasses[at] = best;
        }
    }

    /** Ranked classes for every requested model position in one pass. */
    public Top[][] predict(int[] inputIds, int[] positions, int topK) {
        float[][] raw = logits(inputIds, positions);
        Top[][] out = new Top[raw.length][];
        for (int at = 0; at < raw.length; at++) {
            out[at] = top(raw[at], topK);
        }
        return out;
    }

    private Top[] top(float[] rawLogits, int count) {
        int n = rawLogits.length;
        int size = Math.max(0, Math.min(count, n));
        if (size == 0) return new Top[0];

        float maximum = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            float value = rawLogits[i];
            if (value > maximum) maximum = value;
        }
        double total = 0.0;
        for (int i = 0; i < n; i++) {
            total += (float) Math.exp(rawLogits[i] - maximum);
        }

        int[] bestIdx = new int[size];
        if (size <= 32) {
            int filled = 0;
            for (int i = 0; i < n; i++) {
                float val = rawLogits[i];
                if (filled == size) {
                    int lastIdx = bestIdx[size - 1];
                    int cmp = Float.compare(val, rawLogits[lastIdx]);
                    if (cmp < 0 || (cmp == 0 && i >= lastIdx)) continue;
                }
                int pos = filled < size ? filled++ : size - 1;
                while (pos > 0) {
                    int prevIdx = bestIdx[pos - 1];
                    int cmp = Float.compare(val, rawLogits[prevIdx]);
                    if (cmp > 0 || (cmp == 0 && i < prevIdx)) {
                        bestIdx[pos] = prevIdx;
                        pos--;
                    } else {
                        break;
                    }
                }
                bestIdx[pos] = i;
            }
        } else {
            Integer[] all = new Integer[n];
            for (int i = 0; i < n; i++) all[i] = i;
            Arrays.sort(all, (left, right) -> {
                int byValue = Float.compare(rawLogits[right], rawLogits[left]);
                return byValue != 0 ? byValue : Integer.compare(left, right);
            });
            for (int i = 0; i < size; i++) bestIdx[i] = all[i];
        }

        Top[] out = new Top[size];
        for (int at = 0; at < size; at++) {
            int index = bestIdx[at];
            float expVal = (float) Math.exp(rawLogits[index] - maximum);
            out[at] = new Top(index, rawLogits[index], expVal / total);
        }
        return out;
    }

    private double[] transposedWeightHh(boolean reverse) {
        double[] local = reverse ? weightHhReverseTDouble : weightHhTDouble;
        if (local != null) return local;
        float[] src = reverse ? weightHhReverse : weightHh;
        double[] t = new double[HIDDEN_SIZE * GATE_COUNT];
        for (int g = 0; g < GATE_COUNT; g++) {
            int srcRow = g * HIDDEN_SIZE;
            for (int k = 0; k < HIDDEN_SIZE; k++) {
                t[k * GATE_COUNT + g] = src[srcRow + k];
            }
        }
        if (reverse) weightHhReverseTDouble = t;
        else weightHhTDouble = t;
        return t;
    }

    private double[] biasHhAsDouble(boolean reverse) {
        double[] local = reverse ? biasHhReverseDouble : biasHhDouble;
        if (local != null) return local;
        float[] src = reverse ? biasHhReverse : biasHh;
        double[] d = new double[GATE_COUNT];
        for (int i = 0; i < GATE_COUNT; i++) d[i] = src[i];
        if (reverse) biasHhReverseDouble = d;
        else biasHhDouble = d;
        return d;
    }

    private double[] transposedFc1() {
        double[] local = fc1WeightTDouble;
        if (local != null) return local;
        int classes = this.classCount;
        float[] src = this.fc1Weight;
        double[] transposed = new double[HIDDEN_SIZE * classes];
        for (int c = 0; c < classes; c++) {
            int srcRow = c * HIDDEN_SIZE;
            for (int u = 0; u < HIDDEN_SIZE; u++) {
                transposed[u * classes + c] = src[srcRow + u];
            }
        }
        fc1WeightTDouble = transposed;
        return transposed;
    }

    private double[] fc1BiasAsDouble() {
        double[] local = fc1BiasDouble;
        if (local != null) return local;
        int classes = this.classCount;
        double[] d = new double[classes];
        for (int c = 0; c < classes; c++) d[c] = fc1Bias[c];
        fc1BiasDouble = d;
        return d;
    }

    private void computeFc1Acc(float[] combined, int[] nzIdx, double[] nzVal,
                               double[] wT, double[] b1, double[] acc) {
        int nzCount = 0;
        float[] w0 = this.fc0Weight;
        float[] b0 = this.fc0Bias;
        for (int unit = 0; unit < HIDDEN_SIZE; unit++) {
            float value = (float) (b0[unit] + dot64(combined, 0, w0, unit * (HIDDEN_SIZE * 2)));
            if (value > 0f) {
                nzIdx[nzCount] = unit;
                nzVal[nzCount] = value;
                nzCount++;
            }
        }
        int classes = this.classCount;
        System.arraycopy(b1, 0, acc, 0, classes);
        int k = 0;
        for (; k + 3 < nzCount; k += 4) {
            double v0 = nzVal[k];
            double v1 = nzVal[k + 1];
            double v2 = nzVal[k + 2];
            double v3 = nzVal[k + 3];
            int r0 = nzIdx[k] * classes;
            int r1 = nzIdx[k + 1] * classes;
            int r2 = nzIdx[k + 2] * classes;
            int r3 = nzIdx[k + 3] * classes;
            for (int c = 0; c < classes; c++) {
                acc[c] += v0 * wT[r0 + c] + v1 * wT[r1 + c] + v2 * wT[r2 + c] + v3 * wT[r3 + c];
            }
        }
        for (; k < nzCount; k++) {
            double v = nzVal[k];
            int row = nzIdx[k] * classes;
            for (int c = 0; c < classes; c++) {
                acc[c] += v * wT[row + c];
            }
        }
    }

    /** One LSTM direction up to {@code steps}. When {@code reverse} is true, traverses from the end. */
    private void runLayer(int[] inputIds, int length, boolean reverse, int steps,
                          float[] hiddenStates, Scratch s) {
        float[] weightIh = reverse ? this.weightIhReverse : this.weightIh;
        float[] biasIh = reverse ? this.biasIhReverse : this.biasIh;
        float[] biasHh = reverse ? this.biasHhReverse : this.biasHh;
        AtomicReferenceArray<float[]> projCache = reverse ? this.bwdInputProj : this.fwdInputProj;

        float[] hidden = s.hidden;
        float[] cell = s.cell;
        float[] nextHidden = s.nextHidden;
        float[] nextCell = s.nextCell;
        float[] gates = s.gates;
        double[] gateAcc = s.gateAcc;

        int startPosition = 0;
        if (steps > 0) {
            int firstToken = inputIds[reverse ? (length - 1) : 0];
            FirstStepCache cached = reverse ? cachedBwdFirst : cachedFwdFirst;
            if (cached != null && cached.tokenId == firstToken) {
                System.arraycopy(cached.hidden, 0, hiddenStates, 0, HIDDEN_SIZE);
                System.arraycopy(cached.hidden, 0, hidden, 0, HIDDEN_SIZE);
                System.arraycopy(cached.cell, 0, cell, 0, HIDDEN_SIZE);
                startPosition = 1;
            } else {
                float[] inputProj = getOrComputeInputProj(firstToken, projCache, weightIh, biasIh);
                if (inputProj != null) {
                    for (int gate = 0; gate < GATE_COUNT; gate++) {
                        gates[gate] = inputProj[gate] + biasHh[gate];
                    }
                } else {
                    int embeddingOffset = firstToken * INPUT_SIZE;
                    for (int gate = 0; gate < GATE_COUNT; gate++) {
                        float inputPart = (float) (biasIh[gate]
                                + dot64(embedding, embeddingOffset, weightIh, gate * INPUT_SIZE));
                        gates[gate] = inputPart + biasHh[gate];
                    }
                }
                for (int unit = 0; unit < HIDDEN_SIZE; unit++) {
                    float inputGate = fastSigmoid(gates[unit]);
                    float cellGate = fastTanh(gates[HIDDEN_SIZE * 2 + unit]);
                    float outputGate = fastSigmoid(gates[HIDDEN_SIZE * 3 + unit]);
                    float next = inputGate * cellGate;
                    cell[unit] = next;
                    hidden[unit] = outputGate * fastTanh(next);
                }
                System.arraycopy(hidden, 0, hiddenStates, 0, HIDDEN_SIZE);
                FirstStepCache fresh = new FirstStepCache(firstToken, hidden.clone(), cell.clone());
                if (reverse) cachedBwdFirst = fresh; else cachedFwdFirst = fresh;
                startPosition = 1;
            }
        }

        if (startPosition >= steps) return;
        double[] wHhT = transposedWeightHh(reverse);
        double[] bHhD = biasHhAsDouble(reverse);

        for (int position = startPosition; position < steps; position++) {
            int tokenId = inputIds[reverse ? (length - 1 - position) : position];
            System.arraycopy(bHhD, 0, gateAcc, 0, GATE_COUNT);
            // 4-step register-blocked double outer-product matmul over transposed weightHhT[32][128]:
            // gateAcc[0..127] stays L1-hot and C2 auto-vectorizes into AVX2 double FMA.
            for (int k = 0; k < HIDDEN_SIZE; k += 4) {
                double h0 = hidden[k];
                double h1 = hidden[k + 1];
                double h2 = hidden[k + 2];
                double h3 = hidden[k + 3];
                int r0 = k << 7;
                int r1 = (k + 1) << 7;
                int r2 = (k + 2) << 7;
                int r3 = (k + 3) << 7;
                for (int g = 0; g < GATE_COUNT; g++) {
                    gateAcc[g] += h0 * wHhT[r0 + g] + h1 * wHhT[r1 + g]
                            + h2 * wHhT[r2 + g] + h3 * wHhT[r3 + g];
                }
            }
            float[] inputProj = getOrComputeInputProj(tokenId, projCache, weightIh, biasIh);
            if (inputProj != null) {
                for (int g = 0; g < GATE_COUNT; g++) {
                    gates[g] = inputProj[g] + (float) gateAcc[g];
                }
            } else {
                int embeddingOffset = tokenId * INPUT_SIZE;
                for (int g = 0; g < GATE_COUNT; g++) {
                    float inputPart = (float) (biasIh[g]
                            + dot64(embedding, embeddingOffset, weightIh, g * INPUT_SIZE));
                    gates[g] = inputPart + (float) gateAcc[g];
                }
            }
            for (int unit = 0; unit < HIDDEN_SIZE; unit++) {
                float inputGate = fastSigmoid(gates[unit]);
                float forgetGate = fastSigmoid(gates[HIDDEN_SIZE + unit]);
                float cellGate = fastTanh(gates[HIDDEN_SIZE * 2 + unit]);
                float outputGate = fastSigmoid(gates[HIDDEN_SIZE * 3 + unit]);
                float next = forgetGate * cell[unit] + inputGate * cellGate;
                nextCell[unit] = next;
                nextHidden[unit] = outputGate * fastTanh(next);
            }
            System.arraycopy(nextHidden, 0, hiddenStates, position * HIDDEN_SIZE, HIDDEN_SIZE);
            float[] swapH = hidden; hidden = nextHidden; nextHidden = swapH;
            float[] swapC = cell; cell = nextCell; nextCell = swapC;
        }
    }

    private float[] getOrComputeInputProj(int tokenId, AtomicReferenceArray<float[]> cache,
                                          float[] weightIh, float[] biasIh) {
        if (tokenId >= projCacheSize) return null;
        float[] cached = cache.get(tokenId);
        if (cached != null) return cached;
        float[] proj = new float[GATE_COUNT];
        int embOff = tokenId * INPUT_SIZE;
        for (int gate = 0; gate < GATE_COUNT; gate++) {
            proj[gate] = (float) (biasIh[gate]
                    + dot64(embedding, embOff, weightIh, gate * INPUT_SIZE));
        }
        cache.set(tokenId, proj);
        return proj;
    }

    /** Branchless range-reduced exp for {@code z in [-20, 20]}, accurate to &lt; 1e-11 relative. */
    private static double fastExp(double z) {
        int k = (int) (z * LOG2_E + 1024.5) - 1024;
        double r = z - k * LN_2;
        double p = 1.0 + r * (1.0 + r * (0.5 + r * (INV_6 + r * (INV_24
                + r * (INV_120 + r * (INV_720 + r * (INV_5040
                + r * (INV_40320 + r * INV_362880))))))));
        return Double.longBitsToDouble(((long) k + 1023L) << 52) * p;
    }

    /** Branchless sigmoid accurate to &lt; 6e-8 absolute across all finite floats. */
    static float fastSigmoid(float value) {
        double z = Math.max(-20.0, Math.min(20.0, -value));
        return (float) (1.0 / (1.0 + fastExp(z)));
    }

    /** Branchless tanh accurate to &lt; 8e-8 absolute across all finite floats. */
    static float fastTanh(float value) {
        double c = Math.max(-10.0, Math.min(10.0, value));
        double e2x = fastExp(2.0 * c);
        return (float) ((e2x - 1.0) / (e2x + 1.0));
    }

    /** 4-wide unrolled double accumulation over 64 float32 operands. */
    private static double dot64(float[] values, int offset, float[] weights, int weightOffset) {
        double s0 = 0.0;
        double s1 = 0.0;
        double s2 = 0.0;
        double s3 = 0.0;
        for (int i = 0; i < 64; i += 4) {
            s0 += (double) values[offset + i] * weights[weightOffset + i];
            s1 += (double) values[offset + i + 1] * weights[weightOffset + i + 1];
            s2 += (double) values[offset + i + 2] * weights[weightOffset + i + 2];
            s3 += (double) values[offset + i + 3] * weights[weightOffset + i + 3];
        }
        return (s0 + s1) + (s2 + s3);
    }

    private void validateIds(int[] inputIds) {
        if (inputIds.length == 0) throw new IllegalArgumentException("g2pM input must not be empty.");
        for (int id : inputIds) {
            if (id < 0 || id >= vocabularySize) {
                throw new IllegalArgumentException("Invalid g2pM token id " + id + ".");
            }
        }
    }

    private static float[] tensor(Map<String, float[]> tensors, String name, int... shape) {
        float[] found = tensors.get(name);
        if (found == null) throw new IllegalArgumentException("Missing model tensor " + name + ".");
        int expected = 1;
        for (int size : shape) expected *= size;
        if (found.length != expected) {
            throw new IllegalArgumentException("Tensor " + name + " has " + found.length
                    + " values, expected " + expected + ".");
        }
        return found;
    }
}
