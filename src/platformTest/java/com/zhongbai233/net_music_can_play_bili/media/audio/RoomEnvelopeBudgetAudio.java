package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** 给同一轮无界面基准提供纯 Java 推理和共用的卷积准备路径。 */
public final class RoomEnvelopeBudgetAudio {
    private final RoomEnvelopeWeights weights;
    private final float[] noise;
    private volatile RoomTailConvolver prepared;

    public RoomEnvelopeBudgetAudio(Path directory) throws IOException {
        weights = new RoomEnvelopeWeights(bytes(directory.resolve("model.bin")));
        if (weights.inputs != 72 || weights.outputs != 40) throw new IllegalArgumentException("基准需要 72 项输入和 40 项输出");
        var rawNoise = bytes(directory.resolve("noise.f32")).asFloatBuffer();
        noise = new float[rawNoise.remaining()];
        rawNoise.get(noise);
    }

    public float[] estimate(float[] input) {
        var output = new float[weights.outputs];
        weights.estimate(input, output);
        return output;
    }

    /** 固定脉冲总能量，让模型和参考共用同一段成本可比较的准备逻辑。 */
    public int prepare(float[] controls, double remainingFraction) {
        var impulse = RoomEnvelopeIr.synthesize(controls, noise, 1, remainingFraction);
        prepared = new RoomTailConvolver(512, impulse);
        return impulse.length / 2;
    }

    /** 在相同总能量下报告相对原脉冲的差分能量，包含渐隐和归一化。 */
    public double relativeTailDifference(float[] controls, double remainingFraction) {
        var full = RoomEnvelopeIr.synthesize(controls, noise, 1);
        var limited = RoomEnvelopeIr.synthesize(controls, noise, 1, remainingFraction);
        double diff = 0;
        double power = 0;
        for (int i = 0; i < full.length; i++) {
            double sample = full[i];
            double error = sample - (i < limited.length ? limited[i] : 0);
            diff += error * error;
            power += sample * sample;
        }
        return power == 0 ? 0 : diff / power;
    }

    /** 同一只卷积器连续处理 512 帧块，记录预热后的中位耗时。 */
    public long renderBlockMedian() {
        var convolver = prepared;
        var input = new float[512];
        var output = new float[1024];
        for (int i = 0; i < input.length; i++) input[i] = (float) Math.sin(i * .07);
        var times = new long[48];
        for (int i = -16; i < times.length; i++) {
            long start = System.nanoTime();
            convolver.process(input, output);
            if (i >= 0) times[i] = System.nanoTime() - start;
        }
        if (!Float.isFinite(output[0])) throw new IllegalStateException("卷积输出无效");
        Arrays.sort(times);
        return times[times.length / 2];
    }

    private static ByteBuffer bytes(Path path) throws IOException {
        return ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
    }
}
