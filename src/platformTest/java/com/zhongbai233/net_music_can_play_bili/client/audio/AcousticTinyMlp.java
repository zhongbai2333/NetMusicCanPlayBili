package com.zhongbai233.net_music_can_play_bili.client.audio;

import java.util.List;
import java.util.Random;

/** 在平台测试中离线训练并用纯 Java 执行的单隐层 ReLU 网络。 */
final class AcousticTinyMlp {
    /** 特征数、隐藏单元数及输出数。 */
    private final int inputs, hidden, outputs;
    /** 按层排布的权重和偏置，推理只读。 */
    private final float[] weights;

    /** 使用固定种子初始化各层，方便复现地图留出实验。 */
    AcousticTinyMlp(int inputs, int hidden, int outputs, long seed) {
        this.inputs = inputs;
        this.hidden = hidden;
        this.outputs = outputs;
        weights = new float[hidden * (inputs + 1) + outputs * (hidden + 1)];
        var random = new Random(seed);
        for (int i = 0; i < weights.length; i++) weights[i] = (float) (random.nextGaussian() * .12);
    }

    /** 对所有特征输出残差，复用缓冲区的版本用于训练。 */
    float[] predict(float[] features) {
        var result = new float[outputs];
        predict(features, new float[hidden], result);
        return result;
    }

    private void predict(float[] features, float[] activation, float[] result) {
        int index = 0;
        for (int neuron = 0; neuron < hidden; neuron++) {
            float sum = weights[index++];
            for (int input = 0; input < inputs; input++) sum += features[input] * weights[index++];
            activation[neuron] = Math.max(0, sum);
        }
        for (int output = 0; output < outputs; output++) {
            float sum = weights[index++];
            for (int neuron = 0; neuron < hidden; neuron++) sum += activation[neuron] * weights[index++];
            result[output] = sum;
        }
    }

    /** 用训练地图的均方误差拟合残差，评估地图不参与训练或模型选择。 */
    void fit(List<float[]> features, List<float[]> targets, long seed) {
        var random = new Random(seed);
        var order = new int[features.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        var gradients = new float[weights.length];
        var moments = new float[weights.length];
        var variances = new float[weights.length];
        var activation = new float[hidden];
        var result = new float[outputs];
        var back = new float[hidden];
        int step = 0;
        for (int epoch = 0; epoch < 90; epoch++) {
            for (int i = order.length - 1; i > 0; i--) {
                int swap = random.nextInt(i + 1);
                int saved = order[i];
                order[i] = order[swap];
                order[swap] = saved;
            }
            for (int first = 0; first < order.length; first += 24) {
                int end = Math.min(first + 24, order.length);
                for (int i = first; i < end; i++) {
                    int sample = order[i];
                    float[] input = features.get(sample);
                    float[] target = targets.get(sample);
                    predict(input, activation, result);
                    int index = hidden * (inputs + 1);
                    for (int output = 0; output < outputs; output++) {
                        float error = (result[output] - target[output]) / (end - first);
                        gradients[index++] += error;
                        for (int neuron = 0; neuron < hidden; neuron++) {
                            back[neuron] += error * weights[index];
                            gradients[index++] += error * activation[neuron];
                        }
                    }
                    index = 0;
                    for (int neuron = 0; neuron < hidden; neuron++) {
                        float error = activation[neuron] > 0 ? back[neuron] : 0;
                        back[neuron] = 0;
                        gradients[index++] += error;
                        for (int feature = 0; feature < inputs; feature++) gradients[index++] += error * input[feature];
                    }
                }
                step++;
                double firstCorrection = 1 - Math.pow(.9, step);
                double secondCorrection = 1 - Math.pow(.999, step);
                for (int i = 0; i < weights.length; i++) {
                    moments[i] = .9f * moments[i] + .1f * gradients[i];
                    variances[i] = .999f * variances[i] + .001f * gradients[i] * gradients[i];
                    weights[i] -= (float) (.003 * (moments[i] / firstCorrection)
                            / (Math.sqrt(variances[i] / secondCorrection) + 1e-8));
                    gradients[i] = 0;
                }
            }
        }
    }
}
