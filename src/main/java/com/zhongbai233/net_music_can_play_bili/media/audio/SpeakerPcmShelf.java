package com.zhongbai233.net_music_can_play_bili.media.audio;

/** 无 EFX 时在上传的干声副本上实现同一高频搁架；间接声仍可独立读取原始 PCM。 */
final class SpeakerPcmShelf {
    private final float[] output;
    private final double k;
    private double b0 = 1, b1, b2, a1, a2;
    private double x1, x2, y1, y2;
    private float previousHigh = 1;

    SpeakerPcmShelf(int sampleRate, int blockSize) {
        output = new float[blockSize];
        // OpenAL EFX 的默认高频参考点为 5 kHz，低采样率时限制在奈奎斯特频率以内。
        k = Math.tan(Math.PI * Math.min(5000.0 / sampleRate, .49));
    }

    /** 同一角度直接复用系数。切换时在一块内逐段过渡，旁路时复用输入。 */
    float[] apply(float[] pcm, float high) {
        if (high == 1 && previousHigh == 1) {
            x1 = y1 = pcm[pcm.length - 1];
            x2 = y2 = pcm[pcm.length - 2];
            return pcm;
        }
        if (high == previousHigh) {
            process(pcm, 0, pcm.length);
        } else {
            for (int start = 0; start < pcm.length; start += 32) {
                int end = Math.min(start + 32, pcm.length);
                tune(previousHigh + (high - previousHigh) * end / pcm.length);
                process(pcm, start, end);
            }
            previousHigh = high;
        }
        return output;
    }

    /** 二阶搁架的低频振幅为一，在参考点的振幅为 high。 */
    private void tune(float high) {
        double gain = Math.max(.00001, high);
        double constant = gain * k * k;
        double damping = Math.sqrt(2 * gain) * k;
        double denominator = 1 + damping + constant;
        double square = gain * gain;
        b0 = (square + gain * damping + constant) / denominator;
        b1 = 2 * (constant - square) / denominator;
        b2 = (square - gain * damping + constant) / denominator;
        a1 = 2 * (constant - 1) / denominator;
        a2 = (1 - damping + constant) / denominator;
    }

    private void process(float[] pcm, int start, int end) {
        for (int i = start; i < end; i++) {
            double x = pcm[i];
            double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            output[i] = (float) y;
        }
    }
}
