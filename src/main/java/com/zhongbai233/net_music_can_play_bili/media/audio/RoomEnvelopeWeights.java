package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.nio.ByteBuffer;

/** 按训练端的输入顺序执行纯 Java 单隐层推理。 */
final class RoomEnvelopeWeights {
    /** 输入和输出尺寸由离线文件声明，隐层以 ReLU 激活。 */
    final int inputs, outputs;
    /** 神经元数量与内积缓冲，供同一调用线程复用。 */
    private final int hidden;
    /** 特征标准化和神经网络权重，矩阵按输入维优先。 */
    private final float[] mean, inverseScale, first, bias, second, outputBias;
    /** 推理临时隐藏层，调用方按使用线程创建一个实例。 */
    private final float[] activation;

    /** 从固定的三个尺寸和六段小端浮点数组读取已训练权重。 */
    RoomEnvelopeWeights(ByteBuffer data) {
        inputs = data.getInt();
        hidden = data.getInt();
        outputs = data.getInt();
        if (inputs < 1 || inputs > 256 || hidden < 1 || hidden > 128 || outputs < 1 || outputs > 128) {
            throw new IllegalArgumentException("模型尺寸无效");
        }
        mean = take(data, inputs);
        inverseScale = take(data, inputs);
        first = take(data, inputs * hidden);
        bias = take(data, hidden);
        second = take(data, hidden * outputs);
        outputBias = take(data, outputs);
        activation = new float[hidden];
        if (data.hasRemaining()) throw new IllegalArgumentException("模型权重长度无效");
    }

    private static float[] take(ByteBuffer data, int count) {
        float[] result = new float[count];
        for (int i = 0; i < result.length; i++) result[i] = data.getFloat();
        return result;
    }

    /** 对标准化的输入做两层浮点内积，结果写到调用者的缓冲区。 */
    void estimate(float[] input, float[] output) {
        estimate(input, output, null);
    }

    /** 诊断打开时额外记录实际进入第一层的标准化数值。 */
    void estimate(float[] input, float[] output, float[] normalizedInput) {
        System.arraycopy(bias, 0, activation, 0, hidden);
        for (int i = 0; i < inputs; i++) {
            float normalized = (input[i] - mean[i]) * inverseScale[i];
            if (normalizedInput != null) normalizedInput[i] = normalized;
            int offset = i * hidden;
            for (int h = 0; h < hidden; h++) activation[h] += normalized * first[offset + h];
        }
        System.arraycopy(outputBias, 0, output, 0, outputs);
        for (int h = 0; h < hidden; h++) {
            float value = Math.max(0, activation[h]);
            int offset = h * outputs;
            for (int i = 0; i < outputs; i++) output[i] += value * second[offset + i];
        }
    }

    /** 复制 ReLU 之后的数值，等待后台线程处理下一次推理时仍可查看。 */
    float[] copyHiddenActivation() {
        var result = activation.clone();
        for (int i = 0; i < result.length; i++) result[i] = Math.max(0, result[i]);
        return result;
    }

    float outputWeight(int hiddenIndex, int output) { return second[hiddenIndex * outputs + output]; }

    float inputWeight(int input, int hiddenIndex) { return first[input * hidden + hiddenIndex]; }

    float outputBias(int output) { return outputBias[output]; }
}
