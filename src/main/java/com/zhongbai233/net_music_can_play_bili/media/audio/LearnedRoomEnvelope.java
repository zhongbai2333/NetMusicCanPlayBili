package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 仅在启用实验混响时装入固定版本的包络模型。 */
public final class LearnedRoomEnvelope {
    private final RoomEnvelopeWeights weights;
    private final RoomEnvelopeWeights hallWeights;
    private final float[] noise;

    /** 一次实际推理的只读快照，保留输出层权重用于查看各神经元的贡献。 */
    public static final class Trace {
        private final RoomEnvelopeWeights weights;
        private final float[] observation, input, hidden, output;
        private final long inferenceNanos, synthesisNanos;
        private final boolean hallModel;

        private Trace(RoomEnvelopeWeights weights, float[] observation, float[] input, float[] hidden, float[] output,
                long inferenceNanos, long synthesisNanos, boolean hallModel) {
            this.weights = weights;
            this.observation = observation;
            this.input = input;
            this.hidden = hidden;
            this.output = output;
            this.inferenceNanos = inferenceNanos;
            this.synthesisNanos = synthesisNanos;
            this.hallModel = hallModel;
        }

        public int inputCount() { return input.length; }
        public int hiddenCount() { return hidden.length; }
        public int outputCount() { return output.length; }
        public float input(int index) { return input[index]; }
        public float observation(int index) { return observation[index]; }
        public float activation(int neuron) { return hidden[neuron]; }
        public float output(int index) { return output[index]; }
        public float bias(int outputIndex) { return weights.outputBias(outputIndex); }
        public long inferenceNanos() { return inferenceNanos; }
        public long synthesisNanos() { return synthesisNanos; }
        public boolean hallModel() { return hallModel; }

        /** 对选定输出的直接贡献为 ReLU 激活乘以该输出的权重。 */
        public float contribution(int neuron, int outputIndex) {
            return hidden[neuron] * weights.outputWeight(neuron, outputIndex);
        }

        /** 对指定隐藏神经元在 ReLU 前的直接贡献。 */
        public float inputContribution(int inputIndex, int neuron) {
            return input[inputIndex] * weights.inputWeight(inputIndex, neuron);
        }
    }

    /** 一次模型调用同步产生的播放脉冲和诊断快照。 */
    public record InspectedImpulse(float[] impulse, Trace trace) {}

    public LearnedRoomEnvelope() throws IOException {
        weights = load("room-envelope.bin");
        hallWeights = load("room-hall-envelope.bin");
        noise = RoomEnvelopeNoise.create();
    }

    private static RoomEnvelopeWeights load(String name) throws IOException {
        String resource = "/assets/" + NetMusicCanPlayBili.MODID + "/acoustics/" + name;
        try (var input = LearnedRoomEnvelope.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("找不到混响模型 " + resource);
            var weights = new RoomEnvelopeWeights(ByteBuffer.wrap(input.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN));
            if (weights.inputs != 72 || weights.outputs != 40) throw new IOException("混响模型输入输出尺寸不匹配");
            return weights;
        }
    }

    /** 后台任务从只读几何特征生成脉冲。同一模型实例不能并发调用。 */
    public float[] impulse(float[] features) {
        var active = selectWeights(features);
        return RoomEnvelopeIr.synthesizeLearned(estimate(active, features, null), noise);
    }

    /** 只在 HUD 打开时记录本次正常推理，音频与普通路径共用同一套计算。 */
    public InspectedImpulse inspect(float[] features) {
        var active = selectWeights(features);
        var input = new float[active.inputs];
        long start = System.nanoTime();
        var controls = estimate(active, features, input);
        long inference = System.nanoTime() - start;
        var hidden = active.copyHiddenActivation();
        start = System.nanoTime();
        var impulse = RoomEnvelopeIr.synthesizeLearned(controls, noise);
        long synthesis = System.nanoTime() - start;
        return new InspectedImpulse(impulse, new Trace(active, features.clone(), input, hidden, controls,
                inference, synthesis, active == hallWeights));
    }

    /** 沿用 56 格探测。扣除未命中射线后，六方向平均命中率须达到 80%，命中距离须平均至少 9 格。 */
    private RoomEnvelopeWeights selectWeights(float[] features) {
        if (features[68] <= .5f) return weights;
        double hits = 0;
        double hitDistance = 0;
        for (int offset = 4; offset < 28; offset += 4) {
            double hit = features[offset + 1];
            hits += hit;
            hitDistance += features[offset] + hit - 1;
        }
        return hits >= 4.8 && 56 * hitDistance >= 9 * hits ? hallWeights : weights;
    }

    private static float[] estimate(RoomEnvelopeWeights weights, float[] features, float[] input) {
        var controls = new float[weights.outputs];
        weights.estimate(features, controls, input);
        for (float control : controls) {
            if (!Float.isFinite(control)) throw new IllegalArgumentException("混响模型产生了无效控制点");
        }
        return controls;
    }
}
